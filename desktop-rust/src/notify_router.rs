use crate::config::AppSettings;
use crate::events::{EventBus, SystemEvent};
use crate::telegram::send_message;
use chrono::Utc;
use std::collections::HashMap;
use std::sync::Arc;
use tokio::sync::RwLock;

#[derive(Default)]
pub struct CooldownTracker {
    last_sent: HashMap<String, i64>,
}

impl CooldownTracker {
    pub fn should_send(&mut self, key: &str, now_ts: i64, cooldown_secs: i64) -> bool {
        if let Some(&prev) = self.last_sent.get(key) {
            if now_ts - prev < cooldown_secs {
                return false;
            }
        }
        self.last_sent.insert(key.to_string(), now_ts);
        true
    }
}

/// Spawns a single event-driven Notification Router that listens on `EventBus`
/// and sends deduplicated, cooldown-protected alerts to Telegram.
pub fn spawn_notify_router(events: EventBus, settings: Arc<RwLock<AppSettings>>) {
    tokio::spawn(async move {
        let mut rx = events.subscribe();
        let mut tracker = CooldownTracker::default();

        while let Ok(ev) = rx.recv().await {
            let cfg = settings.read().await.clone();
            if !cfg.telegram.enabled
                || cfg.telegram.bot_token.trim().is_empty()
                || cfg.telegram.chat_id.trim().is_empty()
            {
                continue;
            }

            let now = Utc::now().timestamp();
            let ws = cfg.workspace_name.trim();
            let maybe_msg: Option<(String, i64, String)> = match ev {
                SystemEvent::CameraHealthChanged {
                    cam_id,
                    cam_name,
                    state,
                    detail,
                    ..
                } if cfg.telegram.notify_camera_offline => {
                    let key = format!("cam:{cam_id}:{state}");
                    let icon = if state == "online" { "✅" } else { "🔴" };
                    let state_up = state.to_uppercase();
                    Some((
                        key,
                        900, // 15-min cooldown per camera state
                        format!("{icon} [{ws}] Camera \"{cam_name}\" is now {state_up} ({detail})"),
                    ))
                }
                SystemEvent::QuotaAlert {
                    usage_percent,
                    needs_cleanup,
                    detail,
                    ..
                } if needs_cleanup && cfg.telegram.notify_quota_warning => Some((
                    "drive:quota".to_string(),
                    1800, // 30-min cooldown
                    format!("⚠️ [{ws}] Google Drive at {usage_percent:.1}% (>=80%). {detail}"),
                )),
                SystemEvent::UploadStatusChanged {
                    cam_name,
                    status,
                    detail,
                    ..
                } if status == "retry_wait" && detail.contains("auth failed") => Some((
                    "drive:auth".to_string(),
                    1800,
                    format!("🔐 [{ws}] Drive auth error while uploading {cam_name}: {detail}"),
                )),
                _ => None,
            };

            if let Some((key, cooldown, text)) = maybe_msg {
                if tracker.should_send(&key, now, cooldown) {
                    let _ = send_message(
                        &cfg.telegram.bot_token,
                        &cfg.telegram.chat_id,
                        &cfg.telegram.topic_id,
                        &text,
                    )
                    .await;
                }
            }
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cooldown_tracker_suppresses_duplicates_within_window() {
        let mut ct = CooldownTracker::default();
        assert!(ct.should_send("cam:1:offline", 1000, 900));
        assert!(!ct.should_send("cam:1:offline", 1500, 900));
        assert!(ct.should_send("cam:1:offline", 1901, 900));
    }
}
