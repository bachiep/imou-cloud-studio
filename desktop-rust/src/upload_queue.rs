use crate::catalog::MediaCatalog;
use crate::config::{app_data_dir, AppSettings};
use crate::drive::refresh_access_token;
use crate::events::{EventBus, SystemEvent};
use bytes::Bytes;
use chrono::Utc;
use reqwest::{Body, Client};
use serde::{Deserialize, Serialize};
use std::collections::VecDeque;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::AsyncReadExt;
use tokio::sync::{RwLock, Semaphore};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct QueuedUpload {
    pub segment_id: String,
    pub cam_id: String,
    pub cam_name: String,
    pub file_path: String,
    pub size_bytes: u64,
    pub attempts: u32,
    pub next_retry_ts: i64,
    pub last_error: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct UploadQueueStats {
    pub pending_count: usize,
    pub pending_bytes: u64,
    pub uploaded_total: u64,
    pub failed_attempts: u64,
    pub last_error: String,
}

#[derive(Clone)]
pub struct UploadQueue {
    state_path: PathBuf,
    items: Arc<RwLock<VecDeque<QueuedUpload>>>,
    stats: Arc<RwLock<UploadQueueStats>>,
    catalog: MediaCatalog,
    events: EventBus,
}

impl UploadQueue {
    pub fn open_default(catalog: MediaCatalog, events: EventBus) -> Self {
        Self::open_at(app_data_dir().join("upload_queue.json"), catalog, events)
    }

    pub fn open_at(state_path: PathBuf, catalog: MediaCatalog, events: EventBus) -> Self {
        let restored: VecDeque<QueuedUpload> = std::fs::read_to_string(&state_path)
            .ok()
            .and_then(|s| serde_json::from_str::<Vec<QueuedUpload>>(&s).ok())
            .map(|v| {
                v.into_iter()
                    .filter(|item| Path::new(&item.file_path).exists())
                    .collect()
            })
            .unwrap_or_default();
        let pending_bytes: u64 = restored.iter().map(|i| i.size_bytes).sum();
        let stats = UploadQueueStats {
            pending_count: restored.len(),
            pending_bytes,
            uploaded_total: 0,
            failed_attempts: 0,
            last_error: String::new(),
        };
        Self {
            state_path,
            items: Arc::new(RwLock::new(restored)),
            stats: Arc::new(RwLock::new(stats)),
            catalog,
            events,
        }
    }

    async fn persist(&self) {
        let list: Vec<QueuedUpload> = self.items.read().await.iter().cloned().collect();
        if let Some(parent) = self.state_path.parent() {
            let _ = tokio::fs::create_dir_all(parent).await;
        }
        if let Ok(raw) = serde_json::to_string(&list) {
            let tmp = self.state_path.with_extension("json.tmp");
            if tokio::fs::write(&tmp, raw).await.is_ok() {
                let _ = tokio::fs::rename(&tmp, &self.state_path).await;
            }
        }
        let mut st = self.stats.write().await;
        st.pending_count = list.len();
        st.pending_bytes = list.iter().map(|i| i.size_bytes).sum();
    }

    pub async fn get_stats(&self) -> UploadQueueStats {
        self.stats.read().await.clone()
    }

    pub async fn enqueue(
        &self,
        segment_id: String,
        cam_id: String,
        cam_name: String,
        file_path: PathBuf,
        size_bytes: u64,
        max_staging_gb: f64,
    ) {
        let item = QueuedUpload {
            segment_id: segment_id.clone(),
            cam_id,
            cam_name: cam_name.clone(),
            file_path: file_path.to_string_lossy().to_string(),
            size_bytes,
            attempts: 0,
            next_retry_ts: 0,
            last_error: String::new(),
        };
        {
            let mut q = self.items.write().await;
            q.push_back(item);
            // Enforce FIFO staging disk cap so offline PC never runs out of disk space
            let max_bytes = ((max_staging_gb.max(0.25)) * 1024.0 * 1024.0 * 1024.0) as u64;
            let mut total: u64 = q.iter().map(|x| x.size_bytes).sum();
            while total > max_bytes && q.len() > 1 {
                if let Some(evicted) = q.pop_front() {
                    total = total.saturating_sub(evicted.size_bytes);
                    let _ = std::fs::remove_file(&evicted.file_path);
                }
            }
        }
        self.persist().await;
        self.events.publish(SystemEvent::UploadStatusChanged {
            segment_id,
            cam_name,
            status: "queued".to_string(),
            detail: format!("Queued {:.1} MB for upload", size_bytes as f64 / (1024.0 * 1024.0)),
            ts: Utc::now().timestamp(),
        });
    }

    /// Spawn the background disk-backed upload worker with true concurrent streaming Drive uploads
    /// (bounded by hardware-aware semaphore) and exponential backoff retry.
    pub fn spawn_worker(&self, settings: Arc<RwLock<AppSettings>>) {
        let queue = self.clone();
        tokio::spawn(async move {
            let init_conc = settings
                .read()
                .await
                .download_profile
                .max_total_streams
                .max(1)
                .min(8) as usize;
            let sem = Arc::new(Semaphore::new(init_conc));
            let in_flight: Arc<RwLock<std::collections::HashSet<String>>> =
                Arc::new(RwLock::new(std::collections::HashSet::new()));

            loop {
                let permit = match sem.clone().acquire_owned().await {
                    Ok(p) => p,
                    Err(_) => break,
                };

                let now = Utc::now().timestamp();
                let next_job = {
                    let mut q = queue.items.write().await;
                    let flight = in_flight.read().await;
                    if let Some(pos) = q
                        .iter()
                        .position(|item| item.next_retry_ts <= now && !flight.contains(&item.segment_id))
                    {
                        q.remove(pos)
                    } else {
                        None
                    }
                };

                let Some(mut job) = next_job else {
                    drop(permit);
                    tokio::time::sleep(Duration::from_secs(3)).await;
                    continue;
                };

                in_flight.write().await.insert(job.segment_id.clone());
                let q_task = queue.clone();
                let st_task = Arc::clone(&settings);
                let flight_task = Arc::clone(&in_flight);

                tokio::spawn(async move {
                    let _permit = permit;
                    let seg_id_key = job.segment_id.clone();
                    let cfg = st_task.read().await.clone();
                    let file_path = PathBuf::from(&job.file_path);
                    if !file_path.exists() {
                        q_task.persist().await;
                        flight_task.write().await.remove(&seg_id_key);
                        return;
                    }

                    // Optional Local Disk / NAS copy before cloud upload
                    let local_dir = cfg.drive.local_archive_dir.trim();
                    if !local_dir.is_empty() {
                        let dest_dir = PathBuf::from(local_dir).join(&job.cam_id);
                        if tokio::fs::create_dir_all(&dest_dir).await.is_ok() {
                            if let Some(fname) = file_path.file_name() {
                                let dest = dest_dir.join(fname);
                                let _ = tokio::fs::copy(&file_path, &dest).await;
                            }
                        }
                    }

                    if !cfg.drive.enabled {
                        if !local_dir.is_empty() {
                            let _ = tokio::fs::remove_file(&file_path).await;
                        }
                        q_task.persist().await;
                        flight_task.write().await.remove(&seg_id_key);
                        return;
                    }

                    q_task.events.publish(SystemEvent::UploadStatusChanged {
                        segment_id: job.segment_id.clone(),
                        cam_name: job.cam_name.clone(),
                        status: "uploading".to_string(),
                        detail: format!("Streaming {} to Google Drive...", job.cam_name),
                        ts: Utc::now().timestamp(),
                    });

                    let upload_res = match refresh_access_token(&cfg.drive).await {
                        Ok((tok, exp)) => {
                            let date_ymd = Utc::now().format("%Y-%m-%d").to_string();
                            let target_folder = match crate::drive::ensure_archive_folder_tree(
                                &tok,
                                &cfg.drive.folder_name,
                                &cfg.drive.folder_id,
                                &job.cam_name,
                                &date_ymd,
                            )
                            .await
                            {
                                Ok((root_id, day_id)) => {
                                    let mut w = st_task.write().await;
                                    w.drive.access_token = tok.clone();
                                    w.drive.token_expiry_ms = exp;
                                    if w.drive.folder_id.is_empty() && !root_id.is_empty() {
                                        w.drive.folder_id = root_id;
                                        let _ = crate::config::save_settings(&w);
                                    }
                                    day_id
                                }
                                Err(_) => cfg.drive.folder_id.clone(),
                            };
                            upload_file_streaming(
                                &tok,
                                &target_folder,
                                &file_path,
                                job.size_bytes,
                                &job.cam_id,
                                &date_ymd,
                            )
                            .await
                        }
                        Err(e) => Err(format!("Drive auth failed: {e}")),
                    };

                    match upload_res {
                        Ok(drive_file_id) => {
                            let _ = tokio::fs::remove_file(&file_path).await;
                            q_task.catalog.mark_synced(&job.segment_id, &drive_file_id, true).await;
                            {
                                let mut st = q_task.stats.write().await;
                                st.uploaded_total += 1;
                                st.last_error.clear();
                            }
                            q_task.persist().await;
                            q_task.events.publish(SystemEvent::UploadStatusChanged {
                                segment_id: job.segment_id,
                                cam_name: job.cam_name.clone(),
                                status: "synced".to_string(),
                                detail: format!("Archived {} -> Drive ({})", job.cam_name, drive_file_id),
                                ts: Utc::now().timestamp(),
                            });
                        }
                        Err(err) => {
                            job.attempts += 1;
                            job.last_error = err.clone();
                            let delay = retry_backoff_secs(job.attempts);
                            job.next_retry_ts = Utc::now().timestamp() + delay as i64;
                            {
                                let mut st = q_task.stats.write().await;
                                st.failed_attempts += 1;
                                st.last_error = err.clone();
                            }
                            q_task.items.write().await.push_back(job.clone());
                            q_task.persist().await;
                            q_task.events.publish(SystemEvent::UploadStatusChanged {
                                segment_id: job.segment_id,
                                cam_name: job.cam_name,
                                status: "retry_wait".to_string(),
                                detail: format!("Retry #{} in {}s: {}", job.attempts, delay, err),
                                ts: Utc::now().timestamp(),
                            });
                        }
                    }
                    flight_task.write().await.remove(&seg_id_key);
                });
            }
        });
    }
}

pub fn retry_backoff_secs(attempts: u32) -> u64 {
    let shift = attempts.saturating_sub(1).min(5);
    (15u64.saturating_mul(1u64 << shift)).min(600)
}

/// Zero-RAM-spike streaming resumable upload to Google Drive v3 (reads 64 KiB chunks from disk)
/// into `<Root>/<Camera>/<YYYY-MM-DD>/` with `appProperties` tags so cleanup never touches unrelated Drive files.
pub async fn upload_file_streaming(
    access_token: &str,
    folder_id: &str,
    file_path: &Path,
    size_bytes: u64,
    cam_id: &str,
    date_ymd: &str,
) -> Result<String, String> {
    if size_bytes < 4096 {
        return Err("Segment too small (< 4 KiB)".to_string());
    }
    let filename = file_path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("recording.mp4");
    let app_props = serde_json::json!({
        "imouStudio": "1",
        "camId": cam_id,
        "dateYmd": date_ymd
    });
    let meta = if folder_id.trim().is_empty() {
        serde_json::json!({ "name": filename, "mimeType": "video/mp4", "appProperties": app_props })
    } else {
        serde_json::json!({ "name": filename, "mimeType": "video/mp4", "parents": [folder_id.trim()], "appProperties": app_props })
    };

    let client = Client::builder()
        .connect_timeout(Duration::from_secs(10))
        .build()
        .map_err(|e| e.to_string())?;

    let init = client
        .post("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&supportsAllDrives=true&fields=id")
        .bearer_auth(access_token)
        .header("X-Upload-Content-Type", "video/mp4")
        .header("X-Upload-Content-Length", size_bytes.to_string())
        .json(&meta)
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !init.status().is_success() {
        return Err(format!("Resumable init HTTP {}", init.status().as_u16()));
    }
    let upload_uri = init
        .headers()
        .get("location")
        .and_then(|v| v.to_str().ok())
        .ok_or("Missing resumable upload Location header")?
        .to_string();

    let file = tokio::fs::File::open(file_path).await.map_err(|e| e.to_string())?;
    let stream = futures_util::stream::unfold(file, |mut f| async move {
        let mut buf = vec![0u8; 65536];
        match f.read(&mut buf).await {
            Ok(0) => None,
            Ok(n) => {
                buf.truncate(n);
                Some((Ok::<Bytes, std::io::Error>(Bytes::from(buf)), f))
            }
            Err(e) => Some((Err(e), f)),
        }
    });

    let put = client
        .put(&upload_uri)
        .header("Content-Type", "video/mp4")
        .header("Content-Length", size_bytes.to_string())
        .body(Body::wrap_stream(stream))
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !put.status().is_success() {
        return Err(format!("Drive streaming PUT HTTP {}", put.status().as_u16()));
    }
    let body: serde_json::Value = put.json().await.unwrap_or_default();
    Ok(body
        .get("id")
        .and_then(|v| v.as_str())
        .unwrap_or("uploaded")
        .to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn backoff_scales_and_caps_at_ten_minutes() {
        assert_eq!(retry_backoff_secs(1), 15);
        assert_eq!(retry_backoff_secs(2), 30);
        assert_eq!(retry_backoff_secs(3), 60);
        assert_eq!(retry_backoff_secs(10), 480);
    }

    #[tokio::test]
    async fn queue_enqueues_and_tracks_pending_stats() {
        let uid = uuid::Uuid::new_v4().simple().to_string();
        let tmp_q = std::env::temp_dir().join(format!("imou_q_{uid}.json"));
        let tmp_c = std::env::temp_dir().join(format!("imou_qc_{uid}.json"));
        let fake_mp4 = std::env::temp_dir().join(format!("imou_seg_{uid}.mp4"));
        let _ = std::fs::write(&fake_mp4, vec![0u8; 8192]);

        let cat = MediaCatalog::open_at(tmp_c.clone());
        let bus = EventBus::new();
        let q = UploadQueue::open_at(tmp_q.clone(), cat, bus);
        q.enqueue("seg-1".into(), "cam-1".into(), "Cam 1".into(), fake_mp4.clone(), 8192, 2.0).await;
        let st = q.get_stats().await;
        assert_eq!(st.pending_count, 1);
        assert_eq!(st.pending_bytes, 8192);

        let _ = std::fs::remove_file(tmp_q);
        let _ = std::fs::remove_file(tmp_c);
        let _ = std::fs::remove_file(fake_mp4);
    }
}
