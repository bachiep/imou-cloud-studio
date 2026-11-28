pub mod archiver;
pub mod config;
pub mod drive;
pub mod imou;
pub mod media_proxy;
pub mod telegram;

use archiver::{ArchiverEngine, ArchiverStatus};

use config::{
    load_settings, recommended_concurrency_for_device, save_settings, AppSettings, CameraEntry,
    DeviceHardwareRecommendation,
};
use drive::{
    cleanup_drive_files, get_drive_quota, list_archived_mp4s, parse_rclone_conf_snippet,
    start_drive_oauth_loopback, DriveCleanupResult, DriveFileItem, DriveOAuthOutcome, DriveQuotaInfo,
};
use imou::{
    connect_openapi, discover_lan_cameras, login_imou_account, probe_rtsp_camera,
    DiscoveredLanCamera, ImouAuthResult,
};
use std::sync::Arc;
use tauri::State;
use telegram::{send_test_message, TelegramTestResult};
use tokio::sync::RwLock;

pub struct AppState {
    pub settings: Arc<RwLock<AppSettings>>,
    pub media_port: Arc<RwLock<u16>>,
    pub archiver: ArchiverEngine,
}

#[tauri::command]
async fn get_settings(state: State<'_, AppState>) -> Result<AppSettings, String> {
    Ok(state.settings.read().await.clone())
}

fn detect_local_lan_ip() -> String {
    std::net::UdpSocket::bind("0.0.0.0:0")
        .and_then(|s| {
            s.connect("8.8.8.8:80")?;
            s.local_addr()
        })
        .map(|a| a.ip().to_string())
        .unwrap_or_else(|_| "127.0.0.1".to_string())
}

#[tauri::command]
async fn get_runtime_info(state: State<'_, AppState>) -> Result<serde_json::Value, String> {
    let port = *state.media_port.read().await;
    let cfg = state.settings.read().await.clone();
    let lan_ip = detect_local_lan_ip();
    Ok(serde_json::json!({
        "mediaPort": port,
        "lanIp": lan_ip,
        "lanUrl": format!("http://{lan_ip}:{port}"),
        "lanAuthToken": cfg.lan_auth_token,
        "version": env!("CARGO_PKG_VERSION"),
        "author": "pachipdz",
        "license": "MIT"
    }))
}

#[tauri::command]
async fn update_settings(state: State<'_, AppState>, next: AppSettings) -> Result<AppSettings, String> {
    save_settings(&next)?;
    *state.settings.write().await = next.clone();
    Ok(next)
}

#[tauri::command]
async fn cmd_imou_account_login(
    state: State<'_, AppState>,
    region: String,
    identifier: String,
    password: String,
) -> Result<ImouAuthResult, String> {
    let res = login_imou_account(&region, &identifier, &password).await;
    if res.ok {
        let mut cfg = state.settings.write().await;
        cfg.imou.mode = "account".to_string();
        cfg.imou.region = region;
        cfg.imou.account_identifier = identifier;
        cfg.imou.session_token = res.token.clone();
        if !res.cameras.is_empty() {
            cfg.imou.cameras = res.cameras.clone();
        }
        let _ = save_settings(&cfg);
    }
    Ok(res)
}

#[tauri::command]
async fn cmd_imou_openapi_connect(
    state: State<'_, AppState>,
    region: String,
    app_id: String,
    app_secret: String,
) -> Result<ImouAuthResult, String> {
    let res = connect_openapi(&region, &app_id, &app_secret).await;
    if res.ok {
        let mut cfg = state.settings.write().await;
        cfg.imou.mode = "openapi".to_string();
        cfg.imou.region = region;
        cfg.imou.app_id = app_id;
        cfg.imou.app_secret = app_secret;
        cfg.imou.session_token = res.token.clone();
        // Merge discovered OpenAPI cameras without wiping existing manual RTSP/ONVIF cameras
        for discovered in &res.cameras {
            if !cfg.imou.cameras.iter().any(|c| !c.serial.is_empty() && c.serial == discovered.serial) {
                cfg.imou.cameras.push(discovered.clone());
            }
        }
        let _ = save_settings(&cfg);
    }
    Ok(res)
}

#[tauri::command]
async fn cmd_add_rtsp_camera(
    state: State<'_, AppState>,
    name: String,
    brand: Option<String>,
    serial: String,
    safety_code: String,
    rtsp_url: String,
) -> Result<serde_json::Value, String> {
    let probe = probe_rtsp_camera(&rtsp_url).await;
    let online = probe.is_ok();
    let msg = probe.unwrap_or_else(|e| format!("Saved (offline warning: {e})"));
    let brand_clean = brand.unwrap_or_else(|| "imou".to_string()).trim().to_ascii_lowercase();
    let cam = CameraEntry {
        id: format!("cam-{}", uuid::Uuid::new_v4().simple()),
        name: if name.trim().is_empty() { "Camera".to_string() } else { name.trim().to_string() },
        brand: if brand_clean.is_empty() { "imou".to_string() } else { brand_clean },
        serial: serial.trim().to_string(),
        channel: 0,
        safety_code: safety_code.trim().to_string(),
        rtsp_url: rtsp_url.trim().to_string(),
        hls_url: String::new(),
        model: "RTSP/ONVIF".to_string(),
        source: "rtsp".to_string(),
        online,
    };
    let mut cfg = state.settings.write().await;
    cfg.imou.cameras.push(cam.clone());
    save_settings(&cfg)?;
    Ok(serde_json::json!({ "ok": true, "message": msg, "camera": cam, "cameras": cfg.imou.cameras }))
}

#[tauri::command]
async fn cmd_remove_camera(state: State<'_, AppState>, cam_id: String) -> Result<Vec<CameraEntry>, String> {
    let mut cfg = state.settings.write().await;
    cfg.imou.cameras.retain(|c| c.id != cam_id);
    save_settings(&cfg)?;
    Ok(cfg.imou.cameras.clone())
}

#[tauri::command]
async fn cmd_drive_oauth_signin(
    state: State<'_, AppState>,
    client_id: String,
    client_secret: String,
    folder_name: String,
) -> Result<DriveOAuthOutcome, String> {
    let out = start_drive_oauth_loopback(&client_id, &client_secret, &folder_name).await;
    if out.ok {
        let mut cfg = state.settings.write().await;
        cfg.drive.enabled = true;
        cfg.drive.client_id = client_id;
        cfg.drive.client_secret = client_secret;
        if !out.refresh_token.is_empty() {
            cfg.drive.refresh_token = out.refresh_token.clone();
        }
        cfg.drive.access_token = out.access_token.clone();
        cfg.drive.token_expiry_ms = out.token_expiry_ms;
        cfg.drive.folder_name = folder_name;
        cfg.drive.folder_id = out.folder_id.clone();
        let _ = save_settings(&cfg);
    }
    Ok(out)
}

#[tauri::command]
async fn cmd_drive_import_rclone(
    state: State<'_, AppState>,
    rclone_text: String,
    folder_name: String,
) -> Result<serde_json::Value, String> {
    let (cid, csec, rt) = parse_rclone_conf_snippet(&rclone_text)?;
    let mut cfg = state.settings.write().await;
    cfg.drive.enabled = true;
    cfg.drive.client_id = cid;
    cfg.drive.client_secret = csec;
    cfg.drive.refresh_token = rt;
    cfg.drive.folder_name = if folder_name.trim().is_empty() {
        "ImouCloudStudio".to_string()
    } else {
        folder_name.trim().to_string()
    };
    save_settings(&cfg)?;
    Ok(serde_json::json!({ "ok": true, "message": "Imported rclone.conf credentials successfully." }))
}

#[tauri::command]
async fn cmd_list_drive_files(state: State<'_, AppState>) -> Result<Vec<DriveFileItem>, String> {
    let cfg = state.settings.read().await.clone();
    list_archived_mp4s(&cfg.drive).await
}

#[tauri::command]
async fn cmd_get_drive_quota(state: State<'_, AppState>) -> Result<DriveQuotaInfo, String> {
    let cfg = state.settings.read().await.clone();
    get_drive_quota(&cfg.drive).await
}

#[tauri::command]
async fn cmd_cleanup_drive_files(
    state: State<'_, AppState>,
    target_date_ymd: Option<String>,
    older_than_days: Option<i64>,
) -> Result<DriveCleanupResult, String> {
    let cfg = state.settings.read().await.clone();
    cleanup_drive_files(&cfg.drive, target_date_ymd.as_deref(), older_than_days).await
}

#[tauri::command]
async fn cmd_discover_lan_cameras() -> Result<Vec<DiscoveredLanCamera>, String> {
    Ok(discover_lan_cameras().await)
}

#[tauri::command]
async fn cmd_get_device_profile() -> Result<DeviceHardwareRecommendation, String> {
    Ok(recommended_concurrency_for_device())
}

#[tauri::command]
async fn cmd_archiver_status(state: State<'_, AppState>) -> Result<ArchiverStatus, String> {
    Ok(state.archiver.get_status().await)
}

#[tauri::command]
async fn cmd_archiver_toggle(state: State<'_, AppState>, start: bool) -> Result<ArchiverStatus, String> {
    if start {
        Ok(state.archiver.start(Arc::clone(&state.settings)).await)
    } else {
        state.archiver.stop().await;
        Ok(state.archiver.get_status().await)
    }
}

#[tauri::command]
async fn cmd_test_telegram(
    state: State<'_, AppState>,
    bot_token: String,
    chat_id: String,
    topic_id: String,
    lang: String,
) -> Result<TelegramTestResult, String> {
    let res = send_test_message(&bot_token, &chat_id, &topic_id, &lang).await;
    if res.ok {
        let mut cfg = state.settings.write().await;
        cfg.telegram.enabled = true;
        cfg.telegram.bot_token = bot_token;
        cfg.telegram.chat_id = chat_id;
        cfg.telegram.topic_id = topic_id;
        let _ = save_settings(&cfg);
    }
    Ok(res)
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let settings = Arc::new(RwLock::new(load_settings()));
    let media_port = Arc::new(RwLock::new(18088u16));

    let settings_bg = Arc::clone(&settings);
    let port_bg = Arc::clone(&media_port);

    tauri::Builder::default()
        .manage(AppState {
            settings,
            media_port,
            archiver: ArchiverEngine::new(),
        })
        .setup(move |_app| {
            tauri::async_runtime::spawn(async move {
                let bound = media_proxy::spawn_local_media_server(settings_bg).await;
                *port_bg.write().await = bound;
            });
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            get_settings,
            get_runtime_info,
            update_settings,
            cmd_imou_account_login,
            cmd_imou_openapi_connect,
            cmd_add_rtsp_camera,
            cmd_remove_camera,
            cmd_drive_oauth_signin,
            cmd_drive_import_rclone,
            cmd_list_drive_files,
            cmd_get_drive_quota,
            cmd_cleanup_drive_files,
            cmd_discover_lan_cameras,
            cmd_get_device_profile,
            cmd_archiver_status,
            cmd_archiver_toggle,
            cmd_test_telegram
        ])
        .run(tauri::generate_context!())
        .expect("error while running Imou Cloud Studio");
}
