use directories::ProjectDirs;
use serde::{Deserialize, Serialize};
use std::path::PathBuf;
use uuid::Uuid;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct CameraEntry {
    pub id: String,
    pub name: String,
    pub brand: String, // "imou" | "dahua" | "hikvision" | "ezviz" | "tapo" | "reolink" | "onvif"
    pub serial: String,
    pub channel: u32,
    pub safety_code: String,
    pub rtsp_url: String,
    pub sub_rtsp_url: String,
    pub hls_url: String,
    pub model: String,
    pub source: String, // "account" | "openapi" | "rtsp" | "onvif"
    pub online: bool,
}

impl Default for CameraEntry {
    fn default() -> Self {
        Self {
            id: Uuid::new_v4().to_string(),
            name: String::new(),
            brand: "imou".to_string(),
            serial: String::new(),
            channel: 0,
            safety_code: String::new(),
            rtsp_url: String::new(),
            sub_rtsp_url: String::new(),
            hls_url: String::new(),
            model: String::new(),
            source: "rtsp".to_string(),
            online: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct ImouConfig {
    pub mode: String, // "account" | "openapi" | "rtsp"
    pub region: String, // "sg" | "or" | "fk"
    pub account_identifier: String,
    pub session_token: String,
    pub app_id: String,
    pub app_secret: String,
    pub cameras: Vec<CameraEntry>,
}

impl Default for ImouConfig {
    fn default() -> Self {
        Self {
            mode: "account".to_string(),
            region: "sg".to_string(),
            account_identifier: String::new(),
            session_token: String::new(),
            app_id: String::new(),
            app_secret: String::new(),
            cameras: Vec::new(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct DriveConfig {
    pub enabled: bool,
    pub client_id: String,
    pub client_secret: String,
    pub refresh_token: String,
    pub access_token: String,
    pub token_expiry_ms: i64,
    pub folder_name: String,
    pub folder_id: String,
    pub retention_days: u32,
    pub local_archive_dir: String,
    pub max_staging_gb: f64,
    pub segment_seconds: u32,
}

impl Default for DriveConfig {
    fn default() -> Self {
        Self {
            enabled: false,
            client_id: String::new(),
            client_secret: String::new(),
            refresh_token: String::new(),
            access_token: String::new(),
            token_expiry_ms: 0,
            folder_name: "ImouCloudStudio".to_string(),
            folder_id: String::new(),
            retention_days: 180,
            local_archive_dir: String::new(),
            max_staging_gb: 2.0,
            segment_seconds: 300,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct TelegramConfig {
    pub enabled: bool,
    pub bot_token: String,
    pub chat_id: String,
    pub topic_id: String,
    pub notify_camera_offline: bool,
    pub notify_quota_warning: bool,
    pub offline_threshold_secs: u64,
}

impl Default for TelegramConfig {
    fn default() -> Self {
        Self {
            enabled: false,
            bot_token: String::new(),
            chat_id: String::new(),
            topic_id: String::new(),
            notify_camera_offline: true,
            notify_quota_warning: true,
            offline_threshold_secs: 120,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct DownloadProfile {
    pub mode: String, // "auto" | "custom"
    pub streams_per_camera: u8, // 1..8
    pub max_total_streams: u16, // 1..64
}

impl Default for DownloadProfile {
    fn default() -> Self {
        let rec = recommended_concurrency_for_device();
        Self {
            mode: "auto".to_string(),
            streams_per_camera: rec.recommended_per_cam,
            max_total_streams: rec.recommended_total,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DeviceHardwareRecommendation {
    pub cpu_cores: usize,
    pub tier: String, // "light" | "balanced" | "high_performance"
    pub recommended_per_cam: u8,
    pub recommended_total: u16,
}

pub fn recommended_concurrency_for_device() -> DeviceHardwareRecommendation {
    let cores = std::thread::available_parallelism().map(|n| n.get()).unwrap_or(4);
    if cores <= 2 {
        DeviceHardwareRecommendation {
            cpu_cores: cores,
            tier: "light".to_string(),
            recommended_per_cam: 1,
            recommended_total: 4,
        }
    } else if cores <= 6 {
        DeviceHardwareRecommendation {
            cpu_cores: cores,
            tier: "balanced".to_string(),
            recommended_per_cam: 2,
            recommended_total: 8,
        }
    } else if cores <= 12 {
        DeviceHardwareRecommendation {
            cpu_cores: cores,
            tier: "balanced".to_string(),
            recommended_per_cam: 3,
            recommended_total: 16,
        }
    } else {
        DeviceHardwareRecommendation {
            cpu_cores: cores,
            tier: "high_performance".to_string(),
            recommended_per_cam: 4,
            recommended_total: 32,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct AppSettings {
    pub setup_completed: bool,
    pub workspace_name: String,
    pub accent_color: String, // "#ea580c" | "#2563eb" | "#059669" | "#334155"
    pub language: String, // "auto" | "en" | "vi"
    pub timezone: String,
    pub lan_port: u16,
    pub lan_bind_all: bool,
    pub lan_auth_token: String,
    pub download_profile: DownloadProfile,
    pub imou: ImouConfig,
    pub drive: DriveConfig,
    pub telegram: TelegramConfig,
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            setup_completed: false,
            workspace_name: "Imou Cloud Studio".to_string(),
            accent_color: "#ea580c".to_string(),
            language: "auto".to_string(),
            timezone: "UTC".to_string(),
            lan_port: 18088,
            lan_bind_all: false,
            lan_auth_token: Uuid::new_v4().simple().to_string(),
            download_profile: DownloadProfile::default(),
            imou: ImouConfig::default(),
            drive: DriveConfig::default(),
            telegram: TelegramConfig::default(),
        }
    }
}

pub fn app_data_dir() -> PathBuf {
    if let Some(proj) = ProjectDirs::from("com", "pachipdz", "imou-cloud-studio") {
        let dir = proj.data_local_dir().to_path_buf();
        let _ = std::fs::create_dir_all(&dir);
        return dir;
    }
    let dir = std::env::temp_dir().join("imou_cloud_studio_data");
    let _ = std::fs::create_dir_all(&dir);
    dir
}

pub fn config_file_path() -> PathBuf {
    if let Some(proj) = ProjectDirs::from("com", "pachipdz", "imou-cloud-studio") {
        let dir = proj.config_dir().to_path_buf();
        let _ = std::fs::create_dir_all(&dir);
        return dir.join("config.json");
    }
    PathBuf::from("imou-cloud-studio.config.json")
}

pub fn parse_settings_json(raw: &str) -> AppSettings {
    let clean = raw.trim_start_matches('\u{feff}').trim();
    serde_json::from_str::<AppSettings>(clean).unwrap_or_default()
}

pub fn load_settings() -> AppSettings {
    let path = config_file_path();
    match std::fs::read_to_string(&path) {
        Ok(raw) => parse_settings_json(&raw),
        Err(_) => AppSettings::default(),
    }
}

pub fn save_settings(settings: &AppSettings) -> Result<(), String> {
    let path = config_file_path();
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent).map_err(|e| format!("Failed creating config dir: {e}"))?;
    }
    let tmp = path.with_extension("json.tmp");
    let json = serde_json::to_string_pretty(settings).map_err(|e| format!("Serialize error: {e}"))?;
    std::fs::write(&tmp, json).map_err(|e| format!("Write error: {e}"))?;
    std::fs::rename(&tmp, &path).map_err(|e| format!("Atomic rename error: {e}"))?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn default_settings_contain_zero_personal_credentials() {
        let cfg = AppSettings::default();
        assert!(!cfg.setup_completed);
        assert!(cfg.imou.app_id.is_empty());
        assert!(cfg.imou.app_secret.is_empty());
        assert!(cfg.imou.cameras.is_empty());
        assert!(cfg.drive.client_id.is_empty());
        assert!(cfg.drive.refresh_token.is_empty());
        assert!(cfg.telegram.bot_token.is_empty());
        assert!(!cfg.lan_auth_token.is_empty());
    }

    #[test]
    fn parse_settings_strips_utf8_bom_safely() {
        let raw = "\u{feff}{\"setup_completed\":true,\"workspace_name\":\"My Studio\",\"lan_auth_token\":\"tok-123\"}";
        let parsed = parse_settings_json(raw);
        assert!(parsed.setup_completed);
        assert_eq!(parsed.workspace_name, "My Studio");
        assert_eq!(parsed.lan_auth_token, "tok-123");
    }

    #[test]
    fn hardware_recommendation_returns_valid_bounds() {
        let rec = recommended_concurrency_for_device();
        assert!(rec.cpu_cores >= 1);
        assert!(rec.recommended_per_cam >= 1 && rec.recommended_per_cam <= 8);
        assert!(rec.recommended_total >= 4 && rec.recommended_total <= 64);
    }
}
