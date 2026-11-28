use crate::config::AppSettings;
use crate::events::{EventBus, SystemEvent};
use crate::imou::probe_rtsp_camera;
use chrono::Utc;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::sync::RwLock;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CameraHealth {
    pub cam_id: String,
    pub cam_name: String,
    pub state: String, // "online" | "degraded" | "offline" | "unknown"
    pub last_seen_ts: i64,
    pub offline_since_ts: Option<i64>,
    pub consecutive_failures: u32,
    pub latency_ms: u64,
    pub detail: String,
}

#[derive(Clone)]
pub struct CameraWatchdog {
    states: Arc<RwLock<HashMap<String, CameraHealth>>>,
    events: EventBus,
}

impl CameraWatchdog {
    pub fn new(events: EventBus) -> Self {
        Self {
            states: Arc::new(RwLock::new(HashMap::new())),
            events,
        }
    }

    pub async fn record_probe(&self, cam_id: &str, cam_name: &str, ok: bool, latency_ms: u64, detail: String) {
        let now = Utc::now().timestamp();
        let mut transition: Option<String> = None;
        {
            let mut map = self.states.write().await;
            let entry = map.entry(cam_id.to_string()).or_insert_with(|| CameraHealth {
                cam_id: cam_id.to_string(),
                cam_name: cam_name.to_string(),
                state: "unknown".to_string(),
                last_seen_ts: 0,
                offline_since_ts: None,
                consecutive_failures: 0,
                latency_ms: 0,
                detail: String::new(),
            });
            entry.cam_name = cam_name.to_string();
            entry.latency_ms = latency_ms;
            entry.detail = detail.clone();

            let prev = entry.state.clone();
            if ok {
                entry.last_seen_ts = now;
                entry.offline_since_ts = None;
                entry.consecutive_failures = 0;
                entry.state = "online".to_string();
            } else {
                entry.consecutive_failures = entry.consecutive_failures.saturating_add(1);
                if entry.offline_since_ts.is_none() {
                    entry.offline_since_ts = Some(now);
                }
                entry.state = if entry.consecutive_failures >= 2 {
                    "offline".to_string()
                } else {
                    "degraded".to_string()
                };
            }
            if prev != entry.state && (entry.state == "online" || entry.state == "offline") {
                transition = Some(entry.state.clone());
            }
        }

        if let Some(new_state) = transition {
            self.events.publish(SystemEvent::CameraHealthChanged {
                cam_id: cam_id.to_string(),
                cam_name: cam_name.to_string(),
                state: new_state,
                detail,
                ts: now,
            });
        }
    }

    pub async fn snapshot(&self) -> Vec<CameraHealth> {
        let mut list: Vec<CameraHealth> = self.states.read().await.values().cloned().collect();
        list.sort_by(|a, b| a.cam_name.cmp(&b.cam_name));
        list
    }

    pub fn spawn_monitor(&self, settings: Arc<RwLock<AppSettings>>) {
        let wd = self.clone();
        tokio::spawn(async move {
            loop {
                let cams = settings.read().await.imou.cameras.clone();
                for cam in cams {
                    if cam.rtsp_url.trim().is_empty() {
                        continue;
                    }
                    let t0 = Instant::now();
                    match probe_rtsp_camera(&cam.rtsp_url).await {
                        Ok(msg) => {
                            wd.record_probe(&cam.id, &cam.name, true, t0.elapsed().as_millis() as u64, msg)
                                .await;
                        }
                        Err(err) => {
                            wd.record_probe(&cam.id, &cam.name, false, t0.elapsed().as_millis() as u64, err)
                                .await;
                        }
                    }
                }
                tokio::time::sleep(Duration::from_secs(45)).await;
            }
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn watchdog_transitions_degraded_then_offline_and_recovers() {
        let bus = EventBus::new();
        let mut rx = bus.subscribe();
        let wd = CameraWatchdog::new(bus);

        wd.record_probe("c1", "Front", false, 100, "timeout".into()).await;
        assert_eq!(wd.snapshot().await[0].state, "degraded");

        wd.record_probe("c1", "Front", false, 100, "timeout".into()).await;
        assert_eq!(wd.snapshot().await[0].state, "offline");
        let ev1 = rx.recv().await.unwrap();
        matches!(ev1, SystemEvent::CameraHealthChanged { state, .. } if state == "offline");

        wd.record_probe("c1", "Front", true, 12, "ok".into()).await;
        assert_eq!(wd.snapshot().await[0].state, "online");
    }
}
