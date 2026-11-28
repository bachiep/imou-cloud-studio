use crate::config::AppSettings;
use crate::drive::{list_archived_mp4s, refresh_access_token};
use axum::{
    body::Body,
    extract::{Path as AxumPath, Query, State},
    http::{HeaderMap, HeaderValue, StatusCode},
    response::{IntoResponse, Response},
    routing::get,
    Json, Router,
};
use bytes::Bytes;
use chrono::Utc;
use futures_util::StreamExt;
use reqwest::Client;
use serde::Deserialize;
use serde_json::json;
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;
use tokio::process::Command;
use tokio::sync::{mpsc, RwLock};

#[derive(Clone)]
struct CachedCdnUrl {
    url: String,
    expires_at_ms: i64,
}

#[derive(Clone)]
pub struct ProxyState {
    pub settings: Arc<RwLock<AppSettings>>,
    cdn_cache: Arc<RwLock<HashMap<String, CachedCdnUrl>>>,
    hls_active: Arc<RwLock<HashMap<String, i64>>>,
    http: Client,
}

impl ProxyState {
    pub fn new(settings: Arc<RwLock<AppSettings>>) -> Self {
        // Connect timeout only — NO total response timeout so long 30-min MP4 streams never abort at 120s
        let http = Client::builder()
            .connect_timeout(Duration::from_secs(8))
            .build()
            .unwrap_or_else(|_| Client::new());
        Self {
            settings,
            cdn_cache: Arc::new(RwLock::new(HashMap::new())),
            hls_active: Arc::new(RwLock::new(HashMap::new())),
            http,
        }
    }
}

fn with_cors(mut resp: Response) -> Response {
    let h = resp.headers_mut();
    h.insert("access-control-allow-origin", HeaderValue::from_static("*"));
    h.insert(
        "access-control-allow-headers",
        HeaderValue::from_static("X-Imou-Token, Authorization, Range, Content-Type"),
    );
    h.insert(
        "access-control-allow-methods",
        HeaderValue::from_static("GET, POST, OPTIONS"),
    );
    resp
}

pub fn redact_rtsp_url(raw: &str) -> String {
    if let Ok(mut u) = url::Url::parse(raw) {
        if u.password().is_some() {
            let _ = u.set_password(Some("***"));
        }
        return u.to_string();
    }
    raw.to_string()
}

#[derive(Deserialize)]
struct StreamQuery {
    #[serde(rename = "fileId")]
    file_id: String,
    token: Option<String>,
}

fn is_authorized(headers: &HeaderMap, query_tok: Option<&str>, expected: &str) -> bool {
    if expected.is_empty() {
        return false;
    }
    if let Some(h) = headers.get("x-imou-token").and_then(|v| v.to_str().ok()) {
        if h == expected {
            return true;
        }
    }
    if let Some(q) = query_tok {
        if q == expected {
            return true;
        }
    }
    false
}

async fn api_health() -> Response {
    with_cors(Json(json!({ "ok": true, "app": "imou-cloud-studio", "author": "pachipdz" })).into_response())
}

async fn api_cameras(State(st): State<ProxyState>, headers: HeaderMap) -> Response {
    let cfg = st.settings.read().await.clone();
    if !is_authorized(&headers, None, &cfg.lan_auth_token) {
        return with_cors(
            (StatusCode::UNAUTHORIZED, Json(json!({ "ok": false, "error": "Unauthorized" }))).into_response(),
        );
    }
    // Never expose raw RTSP passwords or safety_code over HTTP
    let safe_cams: Vec<serde_json::Value> = cfg
        .imou
        .cameras
        .iter()
        .map(|c| {
            json!({
                "id": c.id,
                "name": c.name,
                "brand": c.brand,
                "serial": c.serial,
                "model": c.model,
                "source": c.source,
                "online": c.online,
                "hasRtsp": !c.rtsp_url.trim().is_empty(),
                "rtspRedacted": redact_rtsp_url(&c.rtsp_url),
                "liveMp4Path": format!("/api/live/mp4/{}", c.id),
                "liveHlsPath": format!("/api/live/hls/{}/index.m3u8", c.id)
            })
        })
        .collect();
    with_cors(
        Json(json!({
            "ok": true,
            "cameras": safe_cams,
            "driveEnabled": cfg.drive.enabled,
            "folderName": cfg.drive.folder_name
        }))
        .into_response(),
    )
}

/// Fast Google Drive streaming endpoint with 10-minute CDN redirect caching + 4 MiB async read-ahead channel.
async fn api_drive_stream(
    State(st): State<ProxyState>,
    headers: HeaderMap,
    Query(q): Query<StreamQuery>,
) -> Response {
    let cfg = st.settings.read().await.clone();
    if !is_authorized(&headers, q.token.as_deref(), &cfg.lan_auth_token) {
        return (StatusCode::UNAUTHORIZED, "Unauthorized").into_response();
    }
    let file_id = q.file_id.trim().to_string();
    if file_id.is_empty() {
        return (StatusCode::BAD_REQUEST, "Missing fileId").into_response();
    }
    let range_hdr = headers
        .get("range")
        .and_then(|v| v.to_str().ok())
        .map(|s| s.to_string());

    let now_ms = Utc::now().timestamp_millis();
    let cached_url = {
        let map = st.cdn_cache.read().await;
        map.get(&file_id)
            .filter(|c| c.expires_at_ms > now_ms)
            .map(|c| c.url.clone())
    };

    let mut upstream_resp = None;
    if let Some(cdn_url) = cached_url {
        let mut req = st.http.get(&cdn_url);
        if let Some(ref r) = range_hdr {
            req = req.header("Range", r);
        }
        if let Ok(resp) = req.send().await {
            if resp.status().is_success() || resp.status() == StatusCode::PARTIAL_CONTENT {
                upstream_resp = Some(resp);
            } else {
                st.cdn_cache.write().await.remove(&file_id);
            }
        }
    }

    if upstream_resp.is_none() {
        let (token, exp_ms) = match refresh_access_token(&cfg.drive).await {
            Ok(pair) => pair,
            Err(e) => return with_cors((StatusCode::BAD_GATEWAY, e).into_response()),
        };
        if token != cfg.drive.access_token {
            let mut w = st.settings.write().await;
            w.drive.access_token = token.clone();
            w.drive.token_expiry_ms = exp_ms;
        }
        // Priority 1: Official Drive v3 alt=media (works reliably on ALL private files with user's own OAuth client)
        // Priority 2: drive.usercontent.google.com fallback
        let enc_id = urlencoding_simple(&file_id);
        let candidates = [
            format!("https://www.googleapis.com/drive/v3/files/{enc_id}?alt=media&supportsAllDrives=true"),
            format!("https://drive.usercontent.google.com/download?id={enc_id}&export=download&confirm=t"),
        ];
        for cand_url in &candidates {
            let mut req = st.http.get(cand_url).bearer_auth(&token);
            if let Some(ref r) = range_hdr {
                req = req.header("Range", r);
            }
            if let Ok(resp) = req.send().await {
                let ct = resp
                    .headers()
                    .get("content-type")
                    .and_then(|v| v.to_str().ok())
                    .unwrap_or("")
                    .to_ascii_lowercase();
                if (resp.status().is_success() || resp.status() == StatusCode::PARTIAL_CONTENT)
                    && !ct.starts_with("text/html")
                {
                    let final_url = resp.url().as_str().to_string();
                    if final_url != *cand_url && final_url.contains("googleusercontent.com") {
                        let mut cache = st.cdn_cache.write().await;
                        cache.retain(|_, v| v.expires_at_ms > now_ms);
                        cache.insert(
                            file_id.clone(),
                            CachedCdnUrl {
                                url: final_url,
                                expires_at_ms: now_ms + 10 * 60_000,
                            },
                        );
                    }
                    upstream_resp = Some(resp);
                    break;
                }
            }
        }
        if upstream_resp.is_none() {
            return with_cors((StatusCode::BAD_GATEWAY, "Google Drive upstream stream unavailable").into_response());
        }
    }

    let resp = upstream_resp.unwrap();
    let status = StatusCode::from_u16(resp.status().as_u16()).unwrap_or(StatusCode::OK);
    let mut out_headers = HeaderMap::new();
    out_headers.insert("content-type", HeaderValue::from_static("video/mp4"));
    out_headers.insert("accept-ranges", HeaderValue::from_static("bytes"));
    for hname in ["content-length", "content-range"] {
        if let Some(v) = resp.headers().get(hname) {
            if let Ok(hv) = HeaderValue::from_bytes(v.as_bytes()) {
                out_headers.insert(hname, hv);
            }
        }
    }

    // 4 MiB async read-ahead bounded channel (64 chunks) decoupling Drive network jitter from video player
    let (tx, rx) = mpsc::channel::<Result<Bytes, std::io::Error>>(64);
    tokio::spawn(async move {
        let mut stream = resp.bytes_stream();
        while let Some(item) = stream.next().await {
            let mapped = item.map_err(|e| std::io::Error::new(std::io::ErrorKind::Other, e));
            if tx.send(mapped).await.is_err() {
                break;
            }
        }
    });

    let body = Body::from_stream(tokio_stream_from_mpsc(rx));
    let mut builder = Response::builder().status(status);
    if let Some(h) = builder.headers_mut() {
        *h = out_headers;
    }
    with_cors(builder.body(body).unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response()))
}

fn tokio_stream_from_mpsc(
    mut rx: mpsc::Receiver<Result<Bytes, std::io::Error>>,
) -> impl futures_util::Stream<Item = Result<Bytes, std::io::Error>> {
    futures_util::stream::poll_fn(move |cx| rx.poll_recv(cx))
}

fn urlencoding_simple(input: &str) -> String {
    url::form_urlencoded::byte_serialize(input.as_bytes()).collect()
}

#[derive(Deserialize)]
struct TokenOnlyQuery {
    token: Option<String>,
}

async fn api_drive_files(
    State(st): State<ProxyState>,
    headers: HeaderMap,
    Query(q): Query<TokenOnlyQuery>,
) -> Response {
    let cfg = st.settings.read().await.clone();
    if !is_authorized(&headers, q.token.as_deref(), &cfg.lan_auth_token) {
        return with_cors((StatusCode::UNAUTHORIZED, "Unauthorized").into_response());
    }
    match list_archived_mp4s(&cfg.drive).await {
        Ok(files) => with_cors(Json(json!({ "ok": true, "files": files })).into_response()),
        Err(e) => with_cors((StatusCode::BAD_GATEWAY, Json(json!({ "ok": false, "error": e }))).into_response()),
    }
}

fn hls_dir_for_cam(cam_id: &str) -> PathBuf {
    let safe: String = cam_id.chars().map(|c| if c.is_ascii_alphanumeric() { c } else { '_' }).collect();
    std::env::temp_dir().join("imou_cloud_studio_hls").join(safe)
}

/// On-demand RTSP -> HLS remuxer (0% video transcode CPU, `-c:v copy`) for any camera brand
/// (Imou, Dahua, Hikvision, EZVIZ, Tapo, Reolink, ONVIF). Auto-stops when idle.
async fn api_live_hls(
    State(st): State<ProxyState>,
    headers: HeaderMap,
    AxumPath((cam_id, file_name)): AxumPath<(String, String)>,
    Query(q): Query<TokenOnlyQuery>,
) -> Response {
    let cfg = st.settings.read().await.clone();
    if !is_authorized(&headers, q.token.as_deref(), &cfg.lan_auth_token) {
        return with_cors((StatusCode::UNAUTHORIZED, "Unauthorized").into_response());
    }
    if file_name.contains("..") || file_name.contains('/') || file_name.contains('\\') {
        return with_cors((StatusCode::BAD_REQUEST, "Invalid segment name").into_response());
    }
    let cam = match cfg.imou.cameras.iter().find(|c| c.id == cam_id) {
        Some(c) if !c.rtsp_url.trim().is_empty() => c.clone(),
        _ => return with_cors((StatusCode::NOT_FOUND, "Camera RTSP URL not configured").into_response()),
    };

    let dir = hls_dir_for_cam(&cam_id);
    let _ = tokio::fs::create_dir_all(&dir).await;
    let now = Utc::now().timestamp();
    let should_spawn = {
        let mut map = st.hls_active.write().await;
        let prev = map.get(&cam_id).copied().unwrap_or(0);
        map.insert(cam_id.clone(), now);
        now - prev > 65
    };

    if should_spawn {
        let out_m3u8 = dir.join("index.m3u8");
        let rtsp = cam.rtsp_url.trim().to_string();
        let active_map = Arc::clone(&st.hls_active);
        let cid_bg = cam_id.clone();
        tokio::spawn(async move {
            let mut cmd = Command::new("ffmpeg");
            #[cfg(windows)]
            cmd.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
            cmd.kill_on_drop(true);
            let mut child = match cmd
                .args([
                    "-hide_banner",
                    "-loglevel",
                    "error",
                    "-rw_timeout",
                    "15000000",
                    "-rtsp_transport",
                    "tcp",
                    "-i",
                    &rtsp,
                    "-c:v",
                    "copy",
                    "-c:a",
                    "aac",
                    "-f",
                    "hls",
                    "-hls_time",
                    "2",
                    "-hls_list_size",
                    "4",
                    "-hls_flags",
                    "delete_segments+append_list",
                ])
                .arg(&out_m3u8)
                .stdout(std::process::Stdio::null())
                .stderr(std::process::Stdio::null())
                .spawn()
            {
                Ok(c) => c,
                Err(_) => {
                    active_map.write().await.remove(&cid_bg);
                    return;
                }
            };
            loop {
                tokio::time::sleep(Duration::from_secs(10)).await;
                if let Ok(Some(_)) = child.try_wait() {
                    active_map.write().await.remove(&cid_bg);
                    break;
                }
                let last_touch = active_map.read().await.get(&cid_bg).copied().unwrap_or(0);
                if Utc::now().timestamp() - last_touch > 60 {
                    let _ = child.kill().await;
                    let _ = child.wait().await;
                    active_map.write().await.remove(&cid_bg);
                    break;
                }
            }
        });
    }

    let target_file = dir.join(&file_name);
    for _ in 0..20 {
        if tokio::fs::metadata(&target_file).await.is_ok() {
            break;
        }
        tokio::time::sleep(Duration::from_millis(250)).await;
    }

    match tokio::fs::read(&target_file).await {
        Ok(bytes) => {
            let ct = if file_name.ends_with(".m3u8") {
                "application/vnd.apple.mpegurl"
            } else {
                "video/mp2t"
            };
            with_cors(
                Response::builder()
                    .status(StatusCode::OK)
                    .header("content-type", ct)
                    .header("cache-control", "no-cache")
                    .body(Body::from(bytes))
                    .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response()),
            )
        }
        Err(_) => with_cors((StatusCode::SERVICE_UNAVAILABLE, "HLS stream warming up (ensure FFmpeg is installed)").into_response()),
    }
}

/// Low-latency live fragmented MP4 stream (`/api/live/mp4/:cam_id`) that plays natively
/// inside Windows WebView2 (Edge/Chromium), Chrome, Firefox, Safari, and Android VideoView
/// with zero JS player dependencies (`-c:v copy -f mp4 -movflags frag_keyframe+empty_moov+default_base_moof`).
async fn api_live_fmp4(
    State(st): State<ProxyState>,
    headers: HeaderMap,
    AxumPath(cam_id): AxumPath<String>,
    Query(q): Query<TokenOnlyQuery>,
) -> Response {
    use tokio::io::AsyncReadExt;

    let cfg = st.settings.read().await.clone();
    if !is_authorized(&headers, q.token.as_deref(), &cfg.lan_auth_token) {
        return (StatusCode::UNAUTHORIZED, "Unauthorized").into_response();
    }
    let cam = match cfg.imou.cameras.iter().find(|c| c.id == cam_id) {
        Some(c) if !c.rtsp_url.trim().is_empty() => c.clone(),
        _ => return (StatusCode::NOT_FOUND, "Camera RTSP URL not configured").into_response(),
    };

    let mut cmd = Command::new("ffmpeg");
    #[cfg(windows)]
    cmd.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
    cmd.kill_on_drop(true);
    let mut child = match cmd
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
            "-c:v",
            "copy",
            "-c:a",
            "aac",
            "-f",
            "mp4",
            "-movflags",
            "frag_keyframe+empty_moov+default_base_moof",
            "pipe:1",
        ])
        .stdout(std::process::Stdio::piped())
        .stderr(std::process::Stdio::null())
        .spawn()
    {
        Ok(c) => c,
        Err(_) => return with_cors((StatusCode::SERVICE_UNAVAILABLE, "FFmpeg not found in PATH").into_response()),
    };

    let mut stdout = match child.stdout.take() {
        Some(s) => s,
        None => {
            let _ = child.kill().await;
            let _ = child.wait().await;
            return with_cors((StatusCode::INTERNAL_SERVER_ERROR, "Failed capturing FFmpeg stdout").into_response());
        }
    };

    let (tx, rx) = mpsc::channel::<Result<Bytes, std::io::Error>>(32);
    tokio::spawn(async move {
        let mut buf = vec![0u8; 32768];
        loop {
            tokio::select! {
                _ = tx.closed() => break,
                read_res = stdout.read(&mut buf) => {
                    match read_res {
                        Ok(0) | Err(_) => break,
                        Ok(n) => {
                            if tx.send(Ok(Bytes::copy_from_slice(&buf[..n]))).await.is_err() {
                                break;
                            }
                        }
                    }
                }
            }
        }
        let _ = child.kill().await;
        let _ = child.wait().await;
    });

    with_cors(
        Response::builder()
            .status(StatusCode::OK)
            .header("content-type", "video/mp4")
            .header("cache-control", "no-store")
            .body(Body::from_stream(tokio_stream_from_mpsc(rx)))
            .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response()),
    )
}

pub async fn spawn_local_media_server(settings: Arc<RwLock<AppSettings>>) -> u16 {
    let cfg = settings.read().await.clone();
    let host = if cfg.lan_bind_all { "0.0.0.0" } else { "127.0.0.1" };
    let bind_addr = format!("{host}:{}", cfg.lan_port);
    let listener = match tokio::net::TcpListener::bind(&bind_addr).await {
        Ok(l) => l,
        Err(_) => tokio::net::TcpListener::bind("127.0.0.1:0").await.expect("bind loopback"),
    };
    let port = listener.local_addr().map(|a| a.port()).unwrap_or(cfg.lan_port);
    let state = ProxyState::new(settings);
    let app = Router::new()
        .route("/api/health", get(api_health))
        .route("/api/cameras", get(api_cameras))
        .route("/api/drive/files", get(api_drive_files))
        .route("/api/drive/stream", get(api_drive_stream))
        .route("/api/live/mp4/:cam_id", get(api_live_fmp4))
        .route("/api/live/hls/:cam_id/:file_name", get(api_live_hls))
        .with_state(state);

    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    port
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn token_auth_enforces_header_or_query_match() {
        let mut hdrs = HeaderMap::new();
        assert!(!is_authorized(&hdrs, Some(""), ""));
        assert!(!is_authorized(&hdrs, None, "secret-123"));
        assert!(is_authorized(&hdrs, Some("secret-123"), "secret-123"));
        hdrs.insert("x-imou-token", HeaderValue::from_static("secret-123"));
        assert!(is_authorized(&hdrs, None, "secret-123"));
    }
}
