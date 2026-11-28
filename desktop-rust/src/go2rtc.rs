use crate::config::{app_data_dir, AppSettings};
use crate::sidecar::resolve_binary;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;
use tokio::process::{Child, Command};
use tokio::sync::{Mutex, RwLock};

pub const GO2RTC_PORT: u16 = 19840;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Go2RtcStatus {
    pub available: bool,
    pub running: bool,
    pub api_base: String,
    pub binary_path: String,
}

/// Manages an embedded `go2rtc` (MIT) sidecar for ultra-low-latency (<0.3s) WebRTC,
/// H.265/HEVC-capable MSE/MP4, and instant JPEG snapshots with single-ingest RTSP sharing.
#[derive(Clone)]
pub struct Go2RtcManager {
    child: Arc<Mutex<Option<Child>>>,
    http: Client,
}

impl Go2RtcManager {
    pub fn new() -> Self {
        let http = Client::builder()
            .connect_timeout(Duration::from_secs(4))
            .build()
            .unwrap_or_else(|_| Client::new());
        Self {
            child: Arc::new(Mutex::new(None)),
            http,
        }
    }

    pub fn api_base(&self) -> String {
        format!("http://127.0.0.1:{GO2RTC_PORT}")
    }

    pub fn config_path() -> PathBuf {
        app_data_dir().join("go2rtc.yaml")
    }

    pub async fn status(&self) -> Go2RtcStatus {
        let bin = resolve_binary("go2rtc");
        let running = self.is_healthy().await;
        Go2RtcStatus {
            available: bin.is_some(),
            running,
            api_base: self.api_base(),
            binary_path: bin.map(|p| p.to_string_lossy().to_string()).unwrap_or_default(),
        }
    }

    pub async fn is_healthy(&self) -> bool {
        self.http
            .get(format!("{}/api", self.api_base()))
            .timeout(Duration::from_millis(800))
            .send()
            .await
            .map(|r| r.status().is_success())
            .unwrap_or(false)
    }

    /// Write clean `go2rtc.yaml` and ensure `go2rtc` is running on loopback `127.0.0.1:19840`.
    pub async fn ensure_started(&self, settings: &AppSettings) -> bool {
        let Some(bin_path) = resolve_binary("go2rtc") else {
            return false;
        };
        if self.is_healthy().await {
            self.sync_streams(settings).await;
            return true;
        }

        let yaml = build_go2rtc_yaml(settings);
        let cfg_path = Self::config_path();
        let _ = tokio::fs::write(&cfg_path, yaml).await;

        let mut guard = self.child.lock().await;
        if let Some(ref mut ch) = *guard {
            if ch.try_wait().ok().flatten().is_none() {
                drop(guard);
                return self.wait_ready().await;
            }
        }

        let mut cmd = Command::new(&bin_path);
        #[cfg(windows)]
        cmd.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
        cmd.kill_on_drop(true);
        if let Ok(ch) = cmd
            .args(["-config"])
            .arg(&cfg_path)
            .stdout(std::process::Stdio::null())
            .stderr(std::process::Stdio::null())
            .spawn()
        {
            *guard = Some(ch);
        }
        drop(guard);
        self.wait_ready().await
    }

    async fn wait_ready(&self) -> bool {
        for _ in 0..20 {
            if self.is_healthy().await {
                return true;
            }
            tokio::time::sleep(Duration::from_millis(150)).await;
        }
        false
    }

    /// Dynamically register/update all camera streams in running `go2rtc` without restarting it.
    pub async fn sync_streams(&self, settings: &AppSettings) {
        if !self.is_healthy().await {
            return;
        }
        for cam in &settings.imou.cameras {
            let main_src = if !cam.rtsp_url.trim().is_empty() {
                cam.rtsp_url.trim()
            } else if !cam.hls_url.trim().is_empty() {
                cam.hls_url.trim()
            } else {
                continue;
            };
            let _ = self
                .http
                .put(format!("{}/api/streams", self.api_base()))
                .query(&[("name", cam.id.as_str()), ("src", main_src)])
                .timeout(Duration::from_secs(3))
                .send()
                .await;

            if !cam.sub_rtsp_url.trim().is_empty() {
                let sub_name = format!("{}_sub", cam.id);
                let _ = self
                    .http
                    .put(format!("{}/api/streams", self.api_base()))
                    .query(&[("name", sub_name.as_str()), ("src", cam.sub_rtsp_url.trim())])
                    .timeout(Duration::from_secs(3))
                    .send()
                    .await;
            }
        }
    }

    /// Proxy a WebRTC SDP Offer to go2rtc and return the SDP Answer (ultra-low-latency <0.3s).
    pub async fn webrtc_exchange(&self, stream_name: &str, offer_sdp: String) -> Result<String, String> {
        let resp = self
            .http
            .post(format!("{}/api/webrtc", self.api_base()))
            .query(&[("src", stream_name)])
            .header("Content-Type", "application/sdp")
            .body(offer_sdp)
            .timeout(Duration::from_secs(8))
            .send()
            .await
            .map_err(|e| format!("go2rtc WebRTC request failed: {e}"))?;
        if !resp.status().is_success() {
            let code = resp.status().as_u16();
            let txt = resp.text().await.unwrap_or_default();
            return Err(format!("go2rtc WebRTC HTTP {code}: {txt}"));
        }
        resp.text().await.map_err(|e| e.to_string())
    }

    /// Grab an instant JPEG snapshot frame from go2rtc's single-ingest stream.
    pub async fn grab_jpeg(&self, stream_name: &str) -> Result<bytes::Bytes, String> {
        let resp = self
            .http
            .get(format!("{}/api/frame.jpeg", self.api_base()))
            .query(&[("src", stream_name)])
            .timeout(Duration::from_secs(5))
            .send()
            .await
            .map_err(|e| e.to_string())?;
        if !resp.status().is_success() {
            return Err(format!("go2rtc snapshot HTTP {}", resp.status().as_u16()));
        }
        resp.bytes().await.map_err(|e| e.to_string())
    }

    pub fn spawn_lifecycle(&self, settings: Arc<RwLock<AppSettings>>) {
        let mgr = self.clone();
        tokio::spawn(async move {
            let cfg = settings.read().await.clone();
            let _ = mgr.ensure_started(&cfg).await;
            loop {
                tokio::time::sleep(Duration::from_secs(20)).await;
                let cfg = settings.read().await.clone();
                if mgr.is_healthy().await {
                    mgr.sync_streams(&cfg).await;
                } else {
                    let _ = mgr.ensure_started(&cfg).await;
                }
            }
        });
    }
}

impl Default for Go2RtcManager {
    fn default() -> Self {
        Self::new()
    }
}

pub fn build_go2rtc_yaml(settings: &AppSettings) -> String {
    let mut lines = vec![
        "api:".to_string(),
        format!("  listen: \"127.0.0.1:{GO2RTC_PORT}\""),
        "  origin: \"*\"".to_string(),
        "rtsp:".to_string(),
        "  listen: \"127.0.0.1:18554\"".to_string(),
        "webrtc:".to_string(),
        "  listen: \":18555\"".to_string(),
        "streams:".to_string(),
    ];
    for cam in &settings.imou.cameras {
        let src = if !cam.rtsp_url.trim().is_empty() {
            cam.rtsp_url.trim()
        } else if !cam.hls_url.trim().is_empty() {
            cam.hls_url.trim()
        } else {
            continue;
        };
        let esc = src.replace('"', "\\\"");
        lines.push(format!("  \"{}\": \"{}\"", cam.id, esc));
        if !cam.sub_rtsp_url.trim().is_empty() {
            let sub_esc = cam.sub_rtsp_url.trim().replace('"', "\\\"");
            lines.push(format!("  \"{}_sub\": \"{}\"", cam.id, sub_esc));
        }
    }
    lines.join("\n") + "\n"
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::CameraEntry;

    #[test]
    fn builds_valid_go2rtc_yaml_for_main_and_sub_streams() {
        let mut cfg = AppSettings::default();
        cfg.imou.cameras.push(CameraEntry {
            id: "cam-1".to_string(),
            name: "Gate".to_string(),
            rtsp_url: "rtsp://admin:pass@192.168.1.50:554/main".to_string(),
            sub_rtsp_url: "rtsp://admin:pass@192.168.1.50:554/sub".to_string(),
            ..Default::default()
        });
        let yaml = build_go2rtc_yaml(&cfg);
        assert!(yaml.contains("127.0.0.1:19840"));
        assert!(yaml.contains("\"cam-1\":"));
        assert!(yaml.contains("\"cam-1_sub\":"));
    }
}
