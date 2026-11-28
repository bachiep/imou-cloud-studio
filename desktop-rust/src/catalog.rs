use crate::config::{app_data_dir, CameraEntry};
use crate::drive::DriveFileItem;
use chrono::{DateTime, NaiveDateTime, Timelike, Utc};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashMap};
use std::path::PathBuf;
use std::sync::Arc;
use tokio::sync::RwLock;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MediaSegment {
    pub segment_id: String,
    pub cam_id: String,
    pub cam_name: String,
    pub date_ymd: String,
    pub start_ts: i64,
    pub end_ts: i64,
    pub duration_secs: u32,
    pub size_bytes: u64,
    pub local_path: String,
    pub drive_file_id: String,
    pub status: String, // "local_only" | "uploading" | "synced" | "drive_only"
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TimelineDayResponse {
    pub cam_id: String,
    pub date_ymd: String,
    pub slots_30m: Vec<bool>,
    pub segments: Vec<MediaSegment>,
    pub total_bytes: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CatalogDateSummary {
    pub date_ymd: String,
    pub segment_count: usize,
    pub total_bytes: u64,
}

#[derive(Clone)]
pub struct MediaCatalog {
    path: PathBuf,
    segments: Arc<RwLock<HashMap<String, MediaSegment>>>,
}

impl MediaCatalog {
    pub fn open_default() -> Self {
        Self::open_at(app_data_dir().join("catalog.json"))
    }

    pub fn open_at(path: PathBuf) -> Self {
        let map: HashMap<String, MediaSegment> = std::fs::read_to_string(&path)
            .ok()
            .and_then(|s| serde_json::from_str::<Vec<MediaSegment>>(&s).ok())
            .map(|list| list.into_iter().map(|seg| (seg.segment_id.clone(), seg)).collect())
            .unwrap_or_default();
        Self {
            path,
            segments: Arc::new(RwLock::new(map)),
        }
    }

    async fn persist(&self) {
        let list: Vec<MediaSegment> = self.segments.read().await.values().cloned().collect();
        if let Some(parent) = self.path.parent() {
            let _ = tokio::fs::create_dir_all(parent).await;
        }
        if let Ok(raw) = serde_json::to_string(&list) {
            let tmp = self.path.with_extension("json.tmp");
            if tokio::fs::write(&tmp, raw).await.is_ok() {
                let _ = tokio::fs::rename(&tmp, &self.path).await;
            }
        }
    }

    pub async fn upsert_segment(&self, seg: MediaSegment) {
        self.segments.write().await.insert(seg.segment_id.clone(), seg);
        self.persist().await;
    }

    pub async fn mark_synced(&self, segment_id: &str, drive_file_id: &str, clear_local: bool) {
        let mut updated = false;
        {
            let mut map = self.segments.write().await;
            if let Some(seg) = map.get_mut(segment_id) {
                seg.drive_file_id = drive_file_id.to_string();
                seg.status = if clear_local { "drive_only" } else { "synced" }.to_string();
                if clear_local {
                    seg.local_path.clear();
                }
                updated = true;
            }
        }
        if updated {
            self.persist().await;
        }
    }

    pub async fn get_segment(&self, segment_id: &str) -> Option<MediaSegment> {
        self.segments.read().await.get(segment_id).cloned()
    }

    pub async fn total_segments(&self) -> usize {
        self.segments.read().await.len()
    }

    /// Merge Drive MP4 items into the local catalog so 24h timeline works per-camera and per-date.
    pub async fn sync_from_drive_files(&self, files: &[DriveFileItem], cameras: &[CameraEntry]) -> usize {
        let mut added = 0usize;
        {
            let mut map = self.segments.write().await;
            for f in files {
                if map.values().any(|s| !s.drive_file_id.is_empty() && s.drive_file_id == f.id) {
                    continue;
                }
                let (cam_id, cam_name, start_ts, date_ymd) = infer_segment_meta(f, cameras);
                let seg_id = format!("drv-{}", f.id);
                map.insert(
                    seg_id.clone(),
                    MediaSegment {
                        segment_id: seg_id,
                        cam_id,
                        cam_name,
                        date_ymd,
                        start_ts,
                        end_ts: start_ts + 300,
                        duration_secs: 300,
                        size_bytes: f.size_bytes,
                        local_path: String::new(),
                        drive_file_id: f.id.clone(),
                        status: "drive_only".to_string(),
                    },
                );
                added += 1;
            }
        }
        if added > 0 {
            self.persist().await;
        }
        added
    }

    pub async fn query_timeline(&self, cam_id: Option<&str>, date_ymd: &str) -> TimelineDayResponse {
        let filter_cam = cam_id.map(|s| s.trim()).filter(|s| !s.is_empty() && *s != "all");
        let target_date = date_ymd.trim();
        let map = self.segments.read().await;
        let mut segs: Vec<MediaSegment> = map
            .values()
            .filter(|s| {
                let cam_ok = match filter_cam {
                    Some(cid) => s.cam_id == cid || s.cam_name.eq_ignore_ascii_case(cid),
                    None => true,
                };
                let date_ok = target_date.is_empty() || s.date_ymd == target_date;
                cam_ok && date_ok
            })
            .cloned()
            .collect();

        segs.sort_by_key(|s| s.start_ts);
        let mut slots = vec![false; 48];
        let mut total_bytes = 0u64;
        for s in &segs {
            total_bytes += s.size_bytes;
            if let Some(dt) = DateTime::from_timestamp(s.start_ts, 0) {
                let minute = (dt.hour() * 60 + dt.minute()) as usize;
                let slot = (minute / 30).min(47);
                slots[slot] = true;
            }
        }

        TimelineDayResponse {
            cam_id: filter_cam.unwrap_or("all").to_string(),
            date_ymd: target_date.to_string(),
            slots_30m: slots,
            segments: segs,
            total_bytes,
        }
    }

    pub async fn list_dates(&self, cam_id: Option<&str>) -> Vec<CatalogDateSummary> {
        let filter_cam = cam_id.map(|s| s.trim()).filter(|s| !s.is_empty() && *s != "all");
        let map = self.segments.read().await;
        let mut by_date: BTreeMap<String, (usize, u64)> = BTreeMap::new();
        for s in map.values() {
            if let Some(cid) = filter_cam {
                if s.cam_id != cid && !s.cam_name.eq_ignore_ascii_case(cid) {
                    continue;
                }
            }
            let entry = by_date.entry(s.date_ymd.clone()).or_insert((0, 0));
            entry.0 += 1;
            entry.1 += s.size_bytes;
        }
        by_date
            .into_iter()
            .rev()
            .map(|(date_ymd, (segment_count, total_bytes))| CatalogDateSummary {
                date_ymd,
                segment_count,
                total_bytes,
            })
            .collect()
    }
}

/// Infer `(cam_id, cam_name, start_ts, date_ymd)` from archived filename `{safe_id}_{YYYY-MM-DD_HH-MM-SS}.mp4`
/// or fall back cleanly to Drive `modified_time`.
pub fn infer_segment_meta(file: &DriveFileItem, cameras: &[CameraEntry]) -> (String, String, i64, String) {
    let mut cam_id = "unassigned".to_string();
    let mut cam_name = "Camera".to_string();
    for c in cameras {
        let safe_id: String = c.id.chars().map(|ch| if ch.is_ascii_alphanumeric() { ch } else { '_' }).collect();
        if file.name.starts_with(&safe_id) || file.name.starts_with(&c.id) || (!c.name.is_empty() && file.name.contains(&c.name)) {
            cam_id = c.id.clone();
            cam_name = c.name.clone();
            break;
        }
    }

    // Try extracting YYYY-MM-DD_HH-MM-SS from filename
    let stem = file.name.trim_end_matches(".mp4");
    if stem.len() >= 19 {
        let tail = &stem[stem.len() - 19..];
        if let Ok(ndt) = NaiveDateTime::parse_from_str(tail, "%Y-%m-%d_%H-%M-%S") {
            let dt = ndt.and_utc();
            return (cam_id, cam_name, dt.timestamp(), dt.format("%Y-%m-%d").to_string());
        }
    }

    // Fallback to RFC3339 modified_time
    if let Ok(dt) = DateTime::parse_from_rfc3339(&file.modified_time) {
        let utc = dt.with_timezone(&Utc);
        return (cam_id, cam_name, utc.timestamp(), utc.format("%Y-%m-%d").to_string());
    }

    let now = Utc::now();
    (cam_id, cam_name, now.timestamp(), now.format("%Y-%m-%d").to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn catalog_queries_per_camera_and_populates_30m_slots() {
        let tmp = std::env::temp_dir().join(format!("imou_cat_test_{}.json", uuid::Uuid::new_v4().simple()));
        let cat = MediaCatalog::open_at(tmp.clone());
        let ts = DateTime::parse_from_rfc3339("2026-11-28T14:35:00Z").unwrap().timestamp();
        cat.upsert_segment(MediaSegment {
            segment_id: "seg-1".to_string(),
            cam_id: "cam-a".to_string(),
            cam_name: "Gate".to_string(),
            date_ymd: "2026-11-28".to_string(),
            start_ts: ts,
            end_ts: ts + 300,
            duration_secs: 300,
            size_bytes: 5_000_000,
            local_path: String::new(),
            drive_file_id: "drv-1".to_string(),
            status: "drive_only".to_string(),
        })
        .await;
        cat.upsert_segment(MediaSegment {
            segment_id: "seg-2".to_string(),
            cam_id: "cam-b".to_string(),
            cam_name: "Yard".to_string(),
            date_ymd: "2026-11-28".to_string(),
            start_ts: ts,
            end_ts: ts + 300,
            duration_secs: 300,
            size_bytes: 3_000_000,
            local_path: String::new(),
            drive_file_id: "drv-2".to_string(),
            status: "drive_only".to_string(),
        })
        .await;

        let day_a = cat.query_timeline(Some("cam-a"), "2026-11-28").await;
        assert_eq!(day_a.segments.len(), 1);
        assert_eq!(day_a.total_bytes, 5_000_000);
        // 14:35 -> 14*2 + 1 = slot 29
        assert!(day_a.slots_30m[29]);
        assert!(!day_a.slots_30m[0]);
        let _ = std::fs::remove_file(tmp);
    }
}
