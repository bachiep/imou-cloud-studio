use crate::config::AppSettings;
use crate::drive::{get_drive_quota, refresh_access_token};
use chrono::Utc;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::process::Command;
use tokio::sync::{RwLock, Semaphore};

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct ArchiverStatus {
    pub running: bool,
    pub active_workers: usize,
    pub uploaded_segments: u64,
    pub last_event: String,
    pub ffmpeg_available: bool,
}

#[derive(Clone)]
pub struct ArchiverEngine {
    running: Arc<AtomicBool>,
    status: Arc<RwLock<ArchiverStatus>>,
}

impl ArchiverEngine {
    pub fn new() -> Self {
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
                    "Ready (FFmpeg detected)".to_string()
                } else {
                    "Idle (install FFmpeg in PATH to enable 24/7 RTSP recording)".to_string()
                },
                ffmpeg_available: ffmpeg_ok,
            })),
        }
    }

    pub async fn get_status(&self) -> ArchiverStatus {
        self.status.read().await.clone()
    }

    pub async fn stop(&self) {
        self.running.store(false, Ordering::SeqCst);
        let mut st = self.status.write().await;
        st.running = false;
        st.active_workers = 0;
        st.last_event = "Archiver paused by user.".to_string();
    }

    pub async fn start(&self, settings: Arc<RwLock<AppSettings>>) -> ArchiverStatus {
        if self.running.swap(true, Ordering::SeqCst) {
            return self.get_status().await;
        }
        let running = Arc::clone(&self.running);
        let status = Arc::clone(&self.status);
        {
            let mut st = status.write().await;
            st.running = true;
            st.last_event = "24/7 Archiver started.".to_string();
        }

        tokio::spawn(async move {
            let mut last_quota_alert_at = 0i64;
            while running.load(Ordering::SeqCst) {
                let cfg = settings.read().await.clone();
                let rtsp_cams: Vec<_> = cfg
                    .imou
                    .cameras
                    .iter()
                    .filter(|c| !c.rtsp_url.trim().is_empty())
                    .cloned()
                    .collect();

                if rtsp_cams.is_empty() {
                    let mut st = status.write().await;
                    st.last_event = "Waiting for RTSP camera(s) to archive...".to_string();
                    drop(st);
                    tokio::time::sleep(Duration::from_secs(10)).await;
                    continue;
                }

                // Check Google Drive >= 80% quota advisor periodically (every 30 min)
                if cfg.drive.enabled && Utc::now().timestamp() - last_quota_alert_at > 1800 {
                    if let Ok(q) = get_drive_quota(&cfg.drive).await {
                        if q.needs_cleanup {
                            last_quota_alert_at = Utc::now().timestamp();
                            let msg = format!(
                                "Google Drive storage at {:.1}% (>=80%). Open Drive Vault to clean up old dates.",
                                q.usage_percent
                            );
                            status.write().await.last_event = msg.clone();
                            if cfg.telegram.enabled && !cfg.telegram.bot_token.is_empty() && !cfg.telegram.chat_id.is_empty() {
                                let _ = crate::telegram::send_message(
                                    &cfg.telegram.bot_token,
                                    &cfg.telegram.chat_id,
                                    &cfg.telegram.topic_id,
                                    &format!("⚠️ Imou Cloud Studio: {msg}"),
                                )
                                .await;
                            }
                        }
                    }
                }

                let max_total = cfg.download_profile.max_total_streams.max(1) as usize;
                let sem = Arc::new(Semaphore::new(max_total));
                let mut handles = Vec::new();

                for cam in rtsp_cams {
                    if !running.load(Ordering::SeqCst) {
                        break;
                    }
                    let permit = match sem.clone().acquire_owned().await {
                        Ok(p) => p,
                        Err(_) => break,
                    };
                    let cfg_clone = cfg.clone();
                    let status_clone = Arc::clone(&status);
                    let running_clone = Arc::clone(&running);

                    handles.push(tokio::spawn(async move {
                        let _permit = permit;
                        status_clone.write().await.active_workers += 1;
                        let out_dir = std::env::temp_dir().join("imou_cloud_studio_staging");
                        let _ = tokio::fs::create_dir_all(&out_dir).await;
                        let safe_id: String = cam
                            .id
                            .chars()
                            .map(|c| if c.is_ascii_alphanumeric() { c } else { '_' })
                            .collect();
                        let stamp = Utc::now().format("%Y-%m-%d_%H-%M-%S");
                        let out_file: PathBuf = out_dir.join(format!("{safe_id}_{stamp}.mp4"));

                        let mut ff = Command::new("ffmpeg");
                        #[cfg(windows)]
                        ff.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
                        ff.kill_on_drop(true);
                        let rec_ok = ff
                            .args([
                                "-hide_banner",
                                "-loglevel",
                                "error",
                                "-rw_timeout",
                                "15000000",
                                "-rtsp_transport",
                                "tcp",
                                "-i",
                                cam.rtsp_url.trim(),
                                "-t",
                                "300",
                                "-c",
                                "copy",
                                "-movflags",
                                "+faststart",
                                "-y",
                            ])
                            .arg(&out_file)
                            .status()
                            .await
                            .map(|s| s.success())
                            .unwrap_or(false);

                        if rec_ok && running_clone.load(Ordering::SeqCst) && cfg_clone.drive.enabled {
                            match refresh_access_token(&cfg_clone.drive).await {
                                Ok((tok, _)) => {
                                    match upload_mp4_to_drive(&tok, &cfg_clone.drive.folder_id, &out_file).await {
                                        Ok(()) => {
                                            let mut st = status_clone.write().await;
                                            st.uploaded_segments += 1;
                                            st.last_event = format!("Archived {} -> Google Drive", cam.name);
                                        }
                                        Err(e) => {
                                            status_clone.write().await.last_event =
                                                format!("Upload failed for {}: {}", cam.name, e);
                                        }
                                    }
                                }
                                Err(e) => {
                                    status_clone.write().await.last_event =
                                        format!("Drive auth failed (re-sign in): {}", e);
                                }
                            }
                        }
                        let _ = tokio::fs::remove_file(&out_file).await;
                        let mut st = status_clone.write().await;
                        if st.active_workers > 0 {
                            st.active_workers -= 1;
                        }
                    }));
                }

                for h in handles {
                    let _ = h.await;
                }
                if running.load(Ordering::SeqCst) {
                    tokio::time::sleep(Duration::from_secs(5)).await;
                }
            }
        });

        self.get_status().await
    }
}

async fn upload_mp4_to_drive(access_token: &str, folder_id: &str, file_path: &PathBuf) -> Result<(), String> {
    let bytes = tokio::fs::read(file_path).await.map_err(|e| e.to_string())?;
    if bytes.len() < 4096 {
        return Err("Segment too small".to_string());
    }
    let filename = file_path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("recording.mp4");
    let meta = if folder_id.is_empty() {
        serde_json::json!({ "name": filename, "mimeType": "video/mp4" })
    } else {
        serde_json::json!({ "name": filename, "mimeType": "video/mp4", "parents": [folder_id] })
    };

    let client = Client::builder().timeout(Duration::from_secs(180)).build().map_err(|e| e.to_string())?;
    let init = client
        .post("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&supportsAllDrives=true")
        .bearer_auth(access_token)
        .header("X-Upload-Content-Type", "video/mp4")
        .header("X-Upload-Content-Length", bytes.len().to_string())
        .json(&meta)
        .send()
        .await
        .map_err(|e| e.to_string())?;
    let upload_uri = init
        .headers()
        .get("location")
        .and_then(|v| v.to_str().ok())
        .ok_or("Missing resumable upload Location header")?
        .to_string();

    let put = client
        .put(&upload_uri)
        .header("Content-Type", "video/mp4")
        .body(bytes)
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !put.status().is_success() {
        return Err(format!("Drive upload HTTP {}", put.status().as_u16()));
    }
    Ok(())
}
