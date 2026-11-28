use chrono::Utc;
use serde::{Deserialize, Serialize};
use std::collections::VecDeque;
use std::sync::Arc;
use tokio::sync::{broadcast, RwLock};

const MAX_RECENT_EVENTS: usize = 80;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum SystemEvent {
    CameraHealthChanged {
        cam_id: String,
        cam_name: String,
        state: String, // "online" | "degraded" | "offline"
        detail: String,
        ts: i64,
    },
    SegmentIndexed {
        segment_id: String,
        cam_id: String,
        cam_name: String,
        date_ymd: String,
        size_bytes: u64,
        ts: i64,
    },
    UploadStatusChanged {
        segment_id: String,
        cam_name: String,
        status: String, // "queued" | "uploading" | "synced" | "retry_wait" | "failed"
        detail: String,
        ts: i64,
    },
    QuotaAlert {
        usage_percent: f64,
        needs_cleanup: bool,
        detail: String,
        ts: i64,
    },
    ArchiverStateChanged {
        running: bool,
        active_workers: usize,
        detail: String,
        ts: i64,
    },
    LogMessage {
        level: String, // "info" | "warn" | "error"
        source: String,
        message: String,
        ts: i64,
    },
}

#[derive(Clone)]
pub struct EventBus {
    tx: broadcast::Sender<SystemEvent>,
    recent: Arc<RwLock<VecDeque<SystemEvent>>>,
}

impl EventBus {
    pub fn new() -> Self {
        let (tx, _) = broadcast::channel(256);
        Self {
            tx,
            recent: Arc::new(RwLock::new(VecDeque::with_capacity(MAX_RECENT_EVENTS))),
        }
    }

    pub fn publish(&self, event: SystemEvent) {
        let _ = self.tx.send(event.clone());
        let recent = Arc::clone(&self.recent);
        if let Ok(handle) = tokio::runtime::Handle::try_current() {
            handle.spawn(async move {
                let mut q = recent.write().await;
                if q.len() >= MAX_RECENT_EVENTS {
                    q.pop_front();
                }
                q.push_back(event);
            });
        } else if let Ok(mut q) = self.recent.try_write() {
            if q.len() >= MAX_RECENT_EVENTS {
                q.pop_front();
            }
            q.push_back(event);
        }
    }

    pub fn log_info(&self, source: &str, message: impl Into<String>) {
        self.publish(SystemEvent::LogMessage {
            level: "info".to_string(),
            source: source.to_string(),
            message: message.into(),
            ts: Utc::now().timestamp(),
        });
    }

    pub fn log_warn(&self, source: &str, message: impl Into<String>) {
        self.publish(SystemEvent::LogMessage {
            level: "warn".to_string(),
            source: source.to_string(),
            message: message.into(),
            ts: Utc::now().timestamp(),
        });
    }

    pub fn subscribe(&self) -> broadcast::Receiver<SystemEvent> {
        self.tx.subscribe()
    }

    pub async fn recent_events(&self, limit: usize) -> Vec<SystemEvent> {
        let q = self.recent.read().await;
        let skip = q.len().saturating_sub(limit.max(1));
        q.iter().skip(skip).cloned().collect()
    }
}

impl Default for EventBus {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn event_bus_broadcasts_and_retains_history() {
        let bus = EventBus::new();
        let mut rx = bus.subscribe();
        bus.log_info("test", "hello world");
        let received = rx.recv().await.expect("receive event");
        match received {
            SystemEvent::LogMessage { source, message, .. } => {
                assert_eq!(source, "test");
                assert_eq!(message, "hello world");
            }
            _ => panic!("unexpected event variant"),
        }
        tokio::time::sleep(std::time::Duration::from_millis(20)).await;
        let hist = bus.recent_events(10).await;
        assert_eq!(hist.len(), 1);
    }
}
