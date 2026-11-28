use crate::config::AppSettings;
use crate::drive::refresh_access_token;
use axum::{
    body::Body,
    extract::{Query, State},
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
use std::sync::Arc;
use std::time::Duration;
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
    http: Client,
}

impl ProxyState {
    pub fn new(settings: Arc<RwLock<AppSettings>>) -> Self {
        let http = Client::builder()
            .connect_timeout(Duration::from_secs(6))
            .timeout(Duration::from_secs(120))
            .build()
            .unwrap();
        Self {
            settings,
            cdn_cache: Arc::new(RwLock::new(HashMap::new())),
            http,
        }
    }
}

#[derive(Deserialize)]
struct StreamQuery {
    #[serde(rename = "fileId")]
    file_id: String,
    token: Option<String>,
}

fn is_authorized(headers: &HeaderMap, query_tok: Option<&str>, expected: &str) -> bool {
    if expected.is_empty() {
        return true;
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

async fn api_health() -> impl IntoResponse {
    Json(json!({ "ok": true, "app": "imou-cloud-studio", "author": "pachipdz" }))
}

async fn api_cameras(State(st): State<ProxyState>, headers: HeaderMap) -> Response {
    let cfg = st.settings.read().await.clone();
    if !is_authorized(&headers, None, &cfg.lan_auth_token) {
        return (StatusCode::UNAUTHORIZED, Json(json!({ "ok": false, "error": "Unauthorized" }))).into_response();
    }
    Json(json!({
        "ok": true,
        "cameras": cfg.imou.cameras,
        "driveEnabled": cfg.drive.enabled,
        "folderName": cfg.drive.folder_name
    }))
    .into_response()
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
        let token = match refresh_access_token(&cfg.drive).await {
            Ok((t, _)) => t,
            Err(e) => return (StatusCode::BAD_GATEWAY, e).into_response(),
        };
        let primary_url = format!(
            "https://drive.usercontent.google.com/download?id={}&export=download&confirm=t",
            urlencoding_simple(&file_id)
        );
        let mut req = st.http.get(&primary_url).bearer_auth(&token);
        if let Some(ref r) = range_hdr {
            req = req.header("Range", r);
        }
        match req.send().await {
            Ok(resp) if resp.status().is_success() || resp.status() == StatusCode::PARTIAL_CONTENT => {
                let final_url = resp.url().as_str().to_string();
                if final_url != primary_url && final_url.contains("googleusercontent.com") {
                    st.cdn_cache.write().await.insert(
                        file_id.clone(),
                        CachedCdnUrl {
                            url: final_url,
                            expires_at_ms: now_ms + 10 * 60_000,
                        },
                    );
                }
                upstream_resp = Some(resp);
            }
            Ok(resp) => {
                return (
                    StatusCode::BAD_GATEWAY,
                    format!("Google Drive upstream HTTP {}", resp.status().as_u16()),
                )
                    .into_response();
            }
            Err(e) => return (StatusCode::BAD_GATEWAY, format!("Upstream error: {e}")).into_response(),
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
    builder.body(body).unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response())
}

fn tokio_stream_from_mpsc(
    mut rx: mpsc::Receiver<Result<Bytes, std::io::Error>>,
) -> impl futures_util::Stream<Item = Result<Bytes, std::io::Error>> {
    futures_util::stream::poll_fn(move |cx| rx.poll_recv(cx))
}

fn urlencoding_simple(input: &str) -> String {
    url::form_urlencoded::byte_serialize(input.as_bytes()).collect()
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
        .route("/api/drive/stream", get(api_drive_stream))
        .with_state(state);

    tokio::spawn(async move {
        let _ = axum::serve(listener, app).await;
    });
    port
}
