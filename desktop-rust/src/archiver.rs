use crate::catalog::{MediaCatalog, MediaSegment};
use crate::config::{app_data_dir, AppSettings, CameraEntry};
use crate::drive::get_drive_quota;
use crate::events::{EventBus, SystemEvent};
use crate::upload_queue::UploadQueue;
use chrono::{NaiveDateTime, Utc};
use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, SystemTime};
use tokio::process::Command;
use tokio::sync::RwLock;

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct ArchiverStatus {
    pub running: bool,
    pub active_workers: usize,
    pub uploaded_segments: u64,
    pub last_event: String,
    pub ffmpeg_available: bool,
}

/// 24/7 Zero-Gap Continuous RTSP Segmenter (`-f segment`) wired into
/// `MediaCatalog` + `UploadQueue` + `EventBus`.
#[derive(Clone)]
pub struct ArchiverEngine {
    running: Arc<AtomicBool>,
    status: Arc<RwLock<ArchiverStatus>>,
    catalog: MediaCatalog,
    queue: UploadQueue,
    events: EventBus,
}

impl ArchiverEngine {
    pub fn new(catalog: MediaCatalog, queue: UploadQueue, events: EventBus) -> Self {
        let ffmpeg_ok = std::process::Command::new("ffmpeg")
            .arg("-version")
            .output()
            .map(|o| o.status.success())
            .unwrap_or(false);
        Self {
            running: Arc::new(AtomicBool::new(false)),
            status: Arc::new(RwLock::new(ArchiverStatus {
                running: false,
                active_workers: 0,
                uploaded_segments: 0,
                last_event: if ffmpeg_ok {
                    "Ready (FFmpeg 0-gap continuous segmenter)".to_string()
                } else {
                    "Idle (install FFmpeg in PATH to enable 24/7 RTSP recording)".to_string()
                },
                ffmpeg_available: ffmpeg_ok,
            })),
            catalog,
            queue,
            events,
        }
    }

    pub async fn get_status(&self) -> ArchiverStatus {
        let mut st = self.status.read().await.clone();
        st.uploaded_segments = self.queue.get_stats().await.uploaded_total;
        st
    }

    pub async fn stop(&self) {
        self.running.store(false, Ordering::SeqCst);
        let mut st = self.status.write().await;
        st.running = false;
        st.active_workers = 0;
        st.last_event = "Archiver paused by user.".to_string();
        self.events.publish(SystemEvent::ArchiverStateChanged {
            running: false,
            active_workers: 0,
            detail: "Archiver paused by user.".to_string(),
            ts: Utc::now().timestamp(),
        });
    }

    pub async fn start(&self, settings: Arc<RwLock<AppSettings>>) -> ArchiverStatus {
        if self.running.swap(true, Ordering::SeqCst) {
            return self.get_status().await;
        }
        let running = Arc::clone(&self.running);
        let status = Arc::clone(&self.status);
        let catalog = self.catalog.clone();
        let queue = self.queue.clone();
        let events = self.events.clone();

        {
            let mut st = status.write().await;
            st.running = true;
            st.last_event = "24/7 0-gap continuous archiver started.".to_string();
        }
        events.publish(SystemEvent::ArchiverStateChanged {
            running: true,
            active_workers: 0,
            detail: "24/7 0-gap continuous archiver started.".to_string(),
            ts: Utc::now().timestamp(),
        });

        tokio::spawn(async move {
            let staging_root = app_data_dir().join("staging");
            let _ = tokio::fs::create_dir_all(&staging_root).await;
            let active_cam_ids: Arc<RwLock<HashSet<String>>> = Arc::new(RwLock::new(HashSet::new()));
            let mut seen_files: HashSet<PathBuf> = HashSet::new();
            let mut last_quota_check = 0i64;

            while running.load(Ordering::SeqCst) {
                let cfg = settings.read().await.clone();
                let seg_secs = cfg.drive.segment_seconds.clamp(30, 1800);
                let rtsp_cams: Vec<CameraEntry> = cfg
                    .imou
                    .cameras
                    .iter()
                    .filter(|c| !c.rtsp_url.trim().is_empty())
                    .cloned()
                    .collect();

                if rtsp_cams.is_empty() {
                    status.write().await.last_event = "Waiting for RTSP camera(s) to archive...".to_string();
                    tokio::time::sleep(Duration::from_secs(5)).await;
                    continue;
                }

                // Spawn one persistent 0-gap FFmpeg segmenter task per camera
                for cam in &rtsp_cams {
                    {
                        let mut active = active_cam_ids.write().await;
                        if active.contains(&cam.id) {
                            continue;
                        }
                        active.insert(cam.id.clone());
                    }
                    let cam_clone = cam.clone();
                    let run_flag = Arc::clone(&running);
                    let st_clone = Arc::clone(&status);
                    let settings_clone = Arc::clone(&settings);
                    let active_clone = Arc::clone(&active_cam_ids);
                    let ev_clone = events.clone();
                    let cam_dir = staging_root.join(sanitize_id(&cam.id));

                    tokio::spawn(async move {
                        let _ = tokio::fs::create_dir_all(&cam_dir).await;
                        let safe_id = sanitize_id(&cam_clone.id);
                        let pattern = cam_dir.join(format!("{safe_id}_%Y-%m-%d_%H-%M-%S.mp4"));
                        let mut backoff = 3u64;

                        while run_flag.load(Ordering::SeqCst) {
                            // Stop recording immediately if the user removed this camera
                            let still_exists = settings_clone
                                .read()
                                .await
                                .imou
                                .cameras
                                .iter()
                                .any(|c| c.id == cam_clone.id && !c.rtsp_url.trim().is_empty());
                            if !still_exists {
                                break;
                            }

                            st_clone.write().await.active_workers += 1;
                            let mut cmd = Command::new("ffmpeg");
                            #[cfg(windows)]
                            cmd.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
                            cmd.kill_on_drop(true);

                            let spawned = cmd
                                .args([
                                    "-hide_banner",
                                    "-loglevel",
                                    "error",
                                    "-rw_timeout",
                                    "15000000",
                                    "-rtsp_transport",
                                    "tcp",
                                    "-i",
                                    cam_clone.rtsp_url.trim(),
                                    "-c",
                                    "copy",
                                    "-f",
                                    "segment",
                                    "-segment_time",
                                    &seg_secs.to_string(),
                                    "-reset_timestamps",
                                    "1",
                                    "-strftime",
                                    "1",
                                    "-segment_format_options",
                                    "movflags=+faststart",
                                ])
                                .arg(&pattern)
                                .stdout(std::process::Stdio::null())
                                .stderr(std::process::Stdio::null())
                                .spawn();

                            match spawned {
                                Ok(mut child) => {
                                    ev_clone.log_info(
                                        "archiver",
                                        format!("0-gap recording active for {}", cam_clone.name),
                                    );
                                    backoff = 3;
                                    while run_flag.load(Ordering::SeqCst) {
                                        let exists = settings_clone
                                            .read()
                                            .await
                                            .imou
                                            .cameras
                                            .iter()
                                            .any(|c| c.id == cam_clone.id);
                                        if !exists {
                                            let _ = child.kill().await;
                                            let _ = child.wait().await;
                                            break;
                                        }
                                        if let Ok(Some(_)) = child.try_wait() {
                                            break;
                                        }
                                        tokio::time::sleep(Duration::from_secs(2)).await;
                                    }
                                    if !run_flag.load(Ordering::SeqCst) {
                                        let _ = child.kill().await;
                                        let _ = child.wait().await;
                                    }
                                }
                                Err(e) => {
                                    st_clone.write().await.last_event =
                                        format!("FFmpeg spawn failed for {}: {e}", cam_clone.name);
                                }
                            }

                            {
                                let mut st = st_clone.write().await;
                                if st.active_workers > 0 {
                                    st.active_workers -= 1;
                                }
                            }

                            if run_flag.load(Ordering::SeqCst) {
                                tokio::time::sleep(Duration::from_secs(backoff)).await;
                                backoff = (backoff * 2).min(30);
                            }
                        }
                        active_clone.write().await.remove(&cam_clone.id);
                    });
                }

                // Prune deleted staging paths so `seen_files` stays O(active staging) forever
                if seen_files.len() > 256 {
                    seen_files.retain(|p| p.exists());
                }

                // Harvest finalized MP4 segments (>3s idle since last write) -> Catalog + UploadQueue
                let now_sys = SystemTime::now();
                for cam in &rtsp_cams {
                    let cam_dir = staging_root.join(sanitize_id(&cam.id));
                    if let Ok(mut rd) = tokio::fs::read_dir(&cam_dir).await {
                        while let Ok(Some(entry)) = rd.next_entry().await {
                            let path = entry.path();
                            if seen_files.contains(&path) {
                                continue;
                            }
                            if path.extension().and_then(|s| s.to_str()) != Some("mp4") {
                                continue;
                            }
                            let Ok(meta) = entry.metadata().await else { continue };
                            let size = meta.len();
                            let modified = meta.modified().unwrap_or(now_sys);
                            let age = now_sys.duration_since(modified).unwrap_or_default();
                            // Only pick up closed segments (not the currently-writing segment)
                            if size < 4096 || age < Duration::from_secs(4) {
                                continue;
                            }

                            seen_files.insert(path.clone());
                            let (start_ts, date_ymd) = parse_stamp_from_path(&path);
                            let seg_id = format!("seg-{}", uuid::Uuid::new_v4().simple());
                            let seg = MediaSegment {
                                segment_id: seg_id.clone(),
                                cam_id: cam.id.clone(),
                                cam_name: cam.name.clone(),
                                date_ymd: date_ymd.clone(),
                                start_ts,
                                end_ts: start_ts + seg_secs as i64,
                                duration_secs: seg_secs,
                                size_bytes: size,
                                local_path: path.to_string_lossy().to_string(),
                                drive_file_id: String::new(),
                                status: "local_only".to_string(),
                            };
                            catalog.upsert_segment(seg).await;
                            events.publish(SystemEvent::SegmentIndexed {
                                segment_id: seg_id.clone(),
                                cam_id: cam.id.clone(),
                                cam_name: cam.name.clone(),
                                date_ymd,
                                size_bytes: size,
                                ts: Utc::now().timestamp(),
                            });
                            queue
                                .enqueue(
                                    seg_id,
                                    cam.id.clone(),
                                    cam.name.clone(),
                                    path,
                                    size,
                                    cfg.drive.max_staging_gb,
                                )
                                .await;
                            status.write().await.last_event =
                                format!("Indexed & queued segment for {}", cam.name);
                        }
                    }
                }

                // Periodic Drive >= 80% quota check (every 30 min) -> publishes to EventBus -> NotifyRouter
                if cfg.drive.enabled && Utc::now().timestamp() - last_quota_check > 1800 {
                    last_quota_check = Utc::now().timestamp();
                    if let Ok(q) = get_drive_quota(&cfg.drive).await {
                        if q.needs_cleanup {
                            let detail = format!(
                                "Used {:.1}/{:.1} GB. Open Drive Vault to clean up old dates.",
                                q.usage_bytes as f64 / 1e9,
                                q.limit_bytes as f64 / 1e9
                            );
                            status.write().await.last_event =
                                format!("Drive storage {:.1}% (>=80%)", q.usage_percent);
                            events.publish(SystemEvent::QuotaAlert {
                                usage_percent: q.usage_percent,
                                needs_cleanup: true,
                                detail,
                                ts: Utc::now().timestamp(),
                            });
                        }
                    }
                }

                tokio::time::sleep(Duration::from_secs(4)).await;
            }
        });

        self.get_status().await
    }
}

fn sanitize_id(id: &str) -> String {
    id.chars()
        .map(|c| if c.is_ascii_alphanumeric() { c } else { '_' })
        .collect()
}

fn parse_stamp_from_path(path: &PathBuf) -> (i64, String) {
    let stem = path.file_stem().and_then(|s| s.to_str()).unwrap_or("");
    if stem.len() >= 19 {
        let tail = &stem[stem.len() - 19..];
        if let Ok(ndt) = NaiveDateTime::parse_from_str(tail, "%Y-%m-%d_%H-%M-%S") {
            let dt = ndt.and_utc();
            return (dt.timestamp(), dt.format("%Y-%m-%d").to_string());
        }
    }
    let now = Utc::now();
    (now.timestamp(), now.format("%Y-%m-%d").to_string())
}
