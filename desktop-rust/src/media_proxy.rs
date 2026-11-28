use crate::archiver::ArchiverEngine;
use crate::catalog::MediaCatalog;
use crate::config::AppSettings;
use crate::drive::{list_archived_mp4s, refresh_access_token};
use crate::events::EventBus;
use crate::go2rtc::Go2RtcManager;
use crate::upload_queue::UploadQueue;
use crate::watchdog::CameraWatchdog;
use axum::{
    body::Body,
    extract::{Path as AxumPath, Query, State},
    http::{HeaderMap, HeaderValue, StatusCode},
    response::{
        sse::{Event as SseEvent, KeepAlive, Sse},
        IntoResponse, Response,
    },
    routing::{get, post},
    Json, Router,
};
use bytes::Bytes;
use chrono::Utc;
use futures_util::StreamExt;
use reqwest::Client;
use serde::Deserialize;
use serde_json::json;
use std::collections::HashMap;
use std::convert::Infallible;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncSeekExt};
use tokio::process::Command;
use tokio::sync::{mpsc, RwLock};

#[derive(Clone)]
struct CachedCdnUrl {
    url: String,
    expires_at_ms: i64,
}

#[derive(Clone)]
struct CachedSnapshot {
    jpeg: Bytes,
    expires_at_ms: i64,
}

#[derive(Clone)]
pub struct ProxyState {
    pub settings: Arc<RwLock<AppSettings>>,
    pub catalog: MediaCatalog,
    pub queue: UploadQueue,
    pub watchdog: CameraWatchdog,
    pub events: EventBus,
    pub archiver: ArchiverEngine,
    pub go2rtc: Go2RtcManager,
    cdn_cache: Arc<RwLock<HashMap<String, CachedCdnUrl>>>,
    hls_active: Arc<RwLock<HashMap<String, i64>>>,
    snap_cache: Arc<RwLock<HashMap<String, CachedSnapshot>>>,
    http: Client,
}

impl ProxyState {
    pub fn new(
        settings: Arc<RwLock<AppSettings>>,
        catalog: MediaCatalog,
        queue: UploadQueue,
        watchdog: CameraWatchdog,
        events: EventBus,
        archiver: ArchiverEngine,
        go2rtc: Go2RtcManager,
    ) -> Self {
        // Connect timeout only — NO total response timeout so long 30-min MP4 streams never abort at 120s
        let http = Client::builder()
            .connect_timeout(Duration::from_secs(8))
            .build()
            .unwrap_or_else(|_| Client::new());
        Self {
            settings,
            catalog,
            queue,
            watchdog,
            events,
            archiver,
            go2rtc,
            cdn_cache: Arc::new(RwLock::new(HashMap::new())),
            hls_active: Arc::new(RwLock::new(HashMap::new())),
            snap_cache: Arc::new(RwLock::new(HashMap::new())),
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
    let health_list = st.watchdog.snapshot().await;
    // Never expose raw RTSP passwords or safety_code over HTTP
    let safe_cams: Vec<serde_json::Value> = cfg
        .imou
        .cameras
        .iter()
        .map(|c| {
            let h = health_list.iter().find(|x| x.cam_id == c.id);
            json!({
                "id": c.id,
                "name": c.name,
                "brand": c.brand,
                "serial": c.serial,
                "model": c.model,
                "source": c.source,
                "online": h.map(|x| x.state == "online").unwrap_or(c.online),
                "healthState": h.map(|x| x.state.as_str()).unwrap_or("unknown"),
                "latencyMs": h.map(|x| x.latency_ms).unwrap_or(0),
                "hasRtsp": !c.rtsp_url.trim().is_empty(),
                "hasSubRtsp": !c.sub_rtsp_url.trim().is_empty(),
                "rtspRedacted": redact_rtsp_url(&c.rtsp_url),
                "liveMp4Path": format!("/api/live/mp4/{}", c.id),
                "liveHlsPath": format!("/api/live/hls/{}/index.m3u8", c.id),
                "webrtcPath": format!("/api/v1/webrtc/{}", c.id),
                "snapshotPath": format!("/api/v1/cameras/{}/snapshot.jpg", c.id)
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
    quality: Option<String>,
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
            let mut cmd = Command::new(crate::sidecar::ffmpeg_bin());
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

    let src_rtsp = if q.quality.as_deref().map(|s| s.eq_ignore_ascii_case("sub")).unwrap_or(false)
        && !cam.sub_rtsp_url.trim().is_empty()
    {
        cam.sub_rtsp_url.trim()
    } else {
        cam.rtsp_url.trim()
    };

    let mut cmd = Command::new(crate::sidecar::ffmpeg_bin());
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
            src_rtsp,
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

#[derive(Deserialize)]
struct TimelineQuery {
    cam_id: Option<String>,
    date: Option<String>,
    sync: Option<bool>,
    token: Option<String>,
}

async fn api_v1_system_status(
    State(st): State<ProxyState>,
    headers: HeaderMap,
    Query(q): Query<TokenOnlyQuery>,
) -> Response {
    let cfg = st.settings.read().await.clone();
    if !is_authorized(&headers, q.token.as_deref(), &cfg.lan_auth_token) {
        return with_cors((StatusCode::UNAUTHORIZED, "Unauthorized").into_response());
    }
    let arch = st.archiver.get_status().await;
    let queue = st.queue.get_stats().await;
    let health = st.watchdog.snapshot().await;
    let recent = st.events.recent_events(25).await;
    let total_segments = st.catalog.total_segments().await;
    let g2 = st.go2rtc.status().await;
    with_cors(
        Json(json!({
            "ok": true,
            "version": env!("CARGO_PKG_VERSION"),
            "workspace": cfg.workspace_name,
            "archiver": arch,
            "go2rtc": g2,
            "uploadQueue": queue,
            "cameraHealth": health,
            "catalogSegments": total_segments,
            "recentEvents": recent
        }))
        .into_response(),
    )
}

async fn api_v1_timeline(
    State(st): State<ProxyState>,
    headers: HeaderMap,
    Query(q): Query<TimelineQuery>,
) -> Response {
    let cfg = st.settings.read().await.clone();
    if !is_authorized(&headers, q.token.as_deref(), &cfg.lan_auth_token) {
        return with_cors((StatusCode::UNAUTHORIZED, "Unauthorized").into_response());
    }
    if q.sync.unwrap_or(false) && cfg.drive.enabled {
        if let Ok(files) = list_archived_mp4s(&cfg.drive).await {
            let _ = st.catalog.sync_from_drive_files(&files, &cfg.imou.cameras).await;
        }
    }
    let date_ymd = q
        .date
        .unwrap_or_else(|| Utc::now().format("%Y-%m-%d").to_string());
    let day = st.catalog.query_timeline(q.cam_id.as_deref(), &date_ymd).await;
    with_cors(Json(json!({ "ok": true, "timeline": day })).into_response())
}

async fn api_v1_timeline_dates(
    State(st): State<ProxyState>,
    headers: HeaderMap,
    Query(q): Query<TimelineQuery>,
) -> Response {
    let cfg = st.settings.read().await.clone();
    if !is_authorized(&headers, q.token.as_deref(), &cfg.lan_auth_token) {
        return with_cors((StatusCode::UNAUTHORIZED, "Unauthorized").into_response());
    }
    let dates = st.catalog.list_dates(q.cam_id.as_deref()).await;
    with_cors(Json(json!({ "ok": true, "dates": dates })).into_response())
}

/// Seamless VOD Range endpoint: serves from local staging disk if still present (0 bandwidth),
/// otherwise proxies from Google Drive v3 with 10-min CDN cache + 4 MiB async read-ahead.
async fn api_v1_vod_stream(
    State(st): State<ProxyState>,
    headers: HeaderMap,
    AxumPath(segment_id): AxumPath<String>,
    Query(q): Query<TokenOnlyQuery>,
) -> Response {
    let cfg = st.settings.read().await.clone();
    if !is_authorized(&headers, q.token.as_deref(), &cfg.lan_auth_token) {
        return with_cors((StatusCode::UNAUTHORIZED, "Unauthorized").into_response());
    }
    let Some(seg) = st.catalog.get_segment(&segment_id).await else {
        return with_cors((StatusCode::NOT_FOUND, "Segment not found in catalog").into_response());
    };

    if !seg.local_path.is_empty() && std::path::Path::new(&seg.local_path).exists() {
        return serve_local_mp4_range(&seg.local_path, &headers).await;
    }
    if !seg.drive_file_id.is_empty() {
        return api_drive_stream(
            State(st),
            headers,
            Query(StreamQuery {
                file_id: seg.drive_file_id,
                token: q.token,
            }),
        )
        .await;
    }
    with_cors((StatusCode::NOT_FOUND, "Segment media unavailable").into_response())
}

async fn serve_local_mp4_range(path: &str, headers: &HeaderMap) -> Response {
    let Ok(mut file) = tokio::fs::File::open(path).await else {
        return with_cors((StatusCode::NOT_FOUND, "Local file missing").into_response());
    };
    let Ok(meta) = file.metadata().await else {
        return with_cors((StatusCode::INTERNAL_SERVER_ERROR, "Metadata error").into_response());
    };
    let total = meta.len();
    let (start, end, is_partial) = parse_byte_range(
        headers.get("range").and_then(|v| v.to_str().ok()),
        total,
    );
    let len = if total == 0 { 0 } else { end.saturating_sub(start) + 1 };
    if file.seek(std::io::SeekFrom::Start(start)).await.is_err() {
        return with_cors((StatusCode::RANGE_NOT_SATISFIABLE, "Invalid range").into_response());
    }
    // Stream the exact requested byte range in 64 KiB chunks (0-RAM spike, no 4 MiB truncation)
    let limited = file.take(len);
    let stream = futures_util::stream::unfold(limited, |mut reader| async move {
        let mut buf = vec![0u8; 65536];
        match reader.read(&mut buf).await {
            Ok(0) => None,
            Ok(n) => {
                buf.truncate(n);
                Some((Ok::<Bytes, std::io::Error>(Bytes::from(buf)), reader))
            }
            Err(e) => Some((Err(e), reader)),
        }
    });
    let mut b = Response::builder()
        .status(if is_partial { StatusCode::PARTIAL_CONTENT } else { StatusCode::OK })
        .header("content-type", "video/mp4")
        .header("accept-ranges", "bytes")
        .header("content-length", len.to_string());
    if is_partial {
        b = b.header("content-range", format!("bytes {start}-{end}/{total}"));
    }
    with_cors(
        b.body(Body::from_stream(stream))
            .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response()),
    )
}

fn parse_byte_range(hdr: Option<&str>, total: u64) -> (u64, u64, bool) {
    if total == 0 {
        return (0, 0, false);
    }
    if let Some(h) = hdr.and_then(|s| s.strip_prefix("bytes=")) {
        if let Some((s_str, e_str)) = h.split_once('-') {
            if let Ok(s) = s_str.trim().parse::<u64>() {
                let e = e_str
                    .trim()
                    .parse::<u64>()
                    .ok()
                    .unwrap_or(total - 1)
                    .min(total - 1);
                if s <= e {
                    return (s, e, true);
                }
            }
        }
    }
    (0, total - 1, false)
}

/// 1-frame JPEG snapshot cached 5s in RAM for fast multi-camera thumbnails.
async fn api_v1_snapshot(
    State(st): State<ProxyState>,
    headers: HeaderMap,
    AxumPath(cam_id): AxumPath<String>,
    Query(q): Query<TokenOnlyQuery>,
) -> Response {
    let cfg = st.settings.read().await.clone();
    if !is_authorized(&headers, q.token.as_deref(), &cfg.lan_auth_token) {
        return with_cors((StatusCode::UNAUTHORIZED, "Unauthorized").into_response());
    }
    let now_ms = Utc::now().timestamp_millis();
    if let Some(hit) = st.snap_cache.read().await.get(&cam_id).filter(|c| c.expires_at_ms > now_ms) {
        return with_cors(
            Response::builder()
                .status(StatusCode::OK)
                .header("content-type", "image/jpeg")
                .header("cache-control", "no-cache")
                .body(Body::from(hit.jpeg.clone()))
                .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response()),
        );
    }
    let cam = match cfg.imou.cameras.iter().find(|c| c.id == cam_id) {
        Some(c) if !c.rtsp_url.trim().is_empty() => c.clone(),
        _ => return with_cors((StatusCode::NOT_FOUND, "Camera not configured").into_response()),
    };
    let src = if !cam.sub_rtsp_url.trim().is_empty() {
        cam.sub_rtsp_url.trim()
    } else {
        cam.rtsp_url.trim()
    };
    let mut cmd = Command::new(crate::sidecar::ffmpeg_bin());
    #[cfg(windows)]
    cmd.creation_flags(0x0800_0000);
    cmd.kill_on_drop(true);
    let out = tokio::time::timeout(
        Duration::from_secs(6),
        cmd.args([
            "-hide_banner",
            "-loglevel",
            "error",
            "-rtsp_transport",
            "tcp",
            "-i",
            src,
            "-frames:v",
            "1",
            "-q:v",
            "5",
            "-f",
            "image2pipe",
            "-vcodec",
            "mjpeg",
            "pipe:1",
        ])
        .output(),
    )
    .await;

    match out {
        Ok(Ok(o)) if o.status.success() && !o.stdout.is_empty() => {
            let bytes = Bytes::from(o.stdout);
            st.snap_cache.write().await.insert(
                cam_id,
                CachedSnapshot {
                    jpeg: bytes.clone(),
                    expires_at_ms: now_ms + 5_000,
                },
            );
            with_cors(
                Response::builder()
                    .status(StatusCode::OK)
                    .header("content-type", "image/jpeg")
                    .header("cache-control", "no-cache")
                    .body(Body::from(bytes))
                    .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response()),
            )
        }
        _ => with_cors((StatusCode::SERVICE_UNAVAILABLE, "Snapshot unavailable").into_response()),
    }
}

/// Real-time Server-Sent Events (SSE) stream for PC WebView2 UI & paired Android clients.
async fn api_v1_events_sse(
    State(st): State<ProxyState>,
    headers: HeaderMap,
    Query(q): Query<TokenOnlyQuery>,
) -> Response {
    let cfg = st.settings.read().await.clone();
    if !is_authorized(&headers, q.token.as_deref(), &cfg.lan_auth_token) {
        return with_cors((StatusCode::UNAUTHORIZED, "Unauthorized").into_response());
    }
    let rx = st.events.subscribe();
    let stream = async_stream_from_broadcast(rx);
    with_cors(
        Sse::new(stream)
            .keep_alive(KeepAlive::new().interval(Duration::from_secs(15)).text("ping"))
            .into_response(),
    )
}

fn async_stream_from_broadcast(
    rx: tokio::sync::broadcast::Receiver<crate::events::SystemEvent>,
) -> impl futures_util::Stream<Item = Result<SseEvent, Infallible>> {
    futures_util::stream::unfold(rx, |mut r| async move {
        loop {
            match r.recv().await {
                Ok(ev) => {
                    let payload = serde_json::to_string(&ev).unwrap_or_else(|_| "{}".to_string());
                    return Some((Ok(SseEvent::default().data(payload)), r));
                }
                Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => continue,
                Err(tokio::sync::broadcast::error::RecvError::Closed) => return None,
            }
        }
    })
}

async fn api_cors_preflight() -> Response {
    with_cors(StatusCode::NO_CONTENT.into_response())
}

/// Ultra-low-latency (<0.3s) WebRTC SDP offer/answer exchange powered by embedded `go2rtc`.
async fn api_v1_webrtc(
    State(st): State<ProxyState>,
    headers: HeaderMap,
    AxumPath(cam_id): AxumPath<String>,
    Query(q): Query<TokenOnlyQuery>,
    offer_sdp: String,
) -> Response {
    let cfg = st.settings.read().await.clone();
    if !is_authorized(&headers, q.token.as_deref(), &cfg.lan_auth_token) {
        return with_cors((StatusCode::UNAUTHORIZED, "Unauthorized").into_response());
    }
    let Some(cam) = cfg.imou.cameras.iter().find(|c| c.id == cam_id) else {
        return with_cors((StatusCode::NOT_FOUND, "Camera not found").into_response());
    };
    if !st.go2rtc.ensure_started(&cfg).await {
        return with_cors((StatusCode::SERVICE_UNAVAILABLE, "go2rtc WebRTC engine unavailable").into_response());
    }
    let use_sub = q
        .quality
        .as_deref()
        .map(|s| s.eq_ignore_ascii_case("sub"))
        .unwrap_or(false)
        && !cam.sub_rtsp_url.trim().is_empty();
    let stream_name = if use_sub {
        format!("{}_sub", cam.id)
    } else {
        cam.id.clone()
    };
    match st.go2rtc.webrtc_exchange(&stream_name, offer_sdp).await {
        Ok(answer_sdp) => with_cors(
            Response::builder()
                .status(StatusCode::OK)
                .header("content-type", "application/sdp")
                .body(Body::from(answer_sdp))
                .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response()),
        ),
        Err(e) => with_cors((StatusCode::BAD_GATEWAY, e).into_response()),
    }
}

pub async fn spawn_local_media_server(
    settings: Arc<RwLock<AppSettings>>,
    catalog: MediaCatalog,
    queue: UploadQueue,
    watchdog: CameraWatchdog,
    events: EventBus,
    archiver: ArchiverEngine,
    go2rtc: Go2RtcManager,
) -> u16 {
    let cfg = settings.read().await.clone();
    let host = if cfg.lan_bind_all { "0.0.0.0" } else { "127.0.0.1" };
    let bind_addr = format!("{host}:{}", cfg.lan_port);
    let listener = match tokio::net::TcpListener::bind(&bind_addr).await {
        Ok(l) => l,
        Err(_) => tokio::net::TcpListener::bind("127.0.0.1:0").await.expect("bind loopback"),
    };
    let port = listener.local_addr().map(|a| a.port()).unwrap_or(cfg.lan_port);
    let state = ProxyState::new(settings, catalog, queue, watchdog, events, archiver, go2rtc);
    let app = Router::new()
        // Legacy v1.x endpoints (100% backward compatible)
        .route("/api/health", get(api_health))
        .route("/api/cameras", get(api_cameras))
        .route("/api/drive/files", get(api_drive_files))
        .route("/api/drive/stream", get(api_drive_stream))
        .route("/api/live/mp4/:cam_id", get(api_live_fmp4))
        .route("/api/live/hls/:cam_id/:file_name", get(api_live_hls))
        // Unified v2.0/v3.0 API v1 endpoints
        .route("/api/v1/system/status", get(api_v1_system_status))
        .route("/api/v1/cameras", get(api_cameras))
        .route("/api/v1/cameras/:cam_id/snapshot.jpg", get(api_v1_snapshot))
        .route("/api/v1/timeline", get(api_v1_timeline))
        .route("/api/v1/timeline/dates", get(api_v1_timeline_dates))
        .route("/api/v1/stream/live/:cam_id", get(api_live_fmp4))
        .route("/api/v1/stream/vod/:segment_id", get(api_v1_vod_stream))
        .route("/api/v1/webrtc/:cam_id", post(api_v1_webrtc).options(api_cors_preflight))
        .route("/api/v1/events", get(api_v1_events_sse))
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
