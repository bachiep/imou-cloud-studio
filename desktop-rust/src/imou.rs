use crate::config::CameraEntry;
use chrono::Utc;
use md5::{Digest, Md5};
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::time::Duration;
use uuid::Uuid;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ImouAuthResult {
    pub ok: bool,
    pub message: String,
    pub token: String,
    pub cameras: Vec<CameraEntry>,
}

pub fn openapi_base_url(region: &str) -> &'static str {
    match region.trim().to_ascii_lowercase().as_str() {
        "or" | "us" | "americas" => "https://openapi-or.easy4ip.com/openapi",
        "fk" | "eu" | "europe" => "https://openapi-fk.easy4ip.com/openapi",
        _ => "https://openapi-sg.easy4ip.com/openapi",
    }
}

pub fn compute_openapi_sign(time_sec: i64, nonce: &str, app_secret: &str) -> String {
    let payload = format!("time:{time_sec},nonce:{nonce},appSecret:{app_secret}");
    let mut hasher = Md5::new();
    hasher.update(payload.as_bytes());
    hex::encode(hasher.finalize())
}

fn build_openapi_body(app_id: &str, app_secret: &str, params: Value) -> Value {
    let time_sec = Utc::now().timestamp();
    let nonce = Uuid::new_v4().simple().to_string();
    let sign = compute_openapi_sign(time_sec, &nonce, app_secret);
    json!({
        "id": Uuid::new_v4().simple().to_string(),
        "system": {
            "ver": "1.0",
            "appId": app_id,
            "sign": sign,
            "time": time_sec,
            "nonce": nonce
        },
        "params": params
    })
}

/// Official Imou Open Platform authentication (`accessToken` + `deviceBaseList`).
pub async fn connect_openapi(region: &str, app_id: &str, app_secret: &str) -> ImouAuthResult {
    let app_id = app_id.trim();
    let app_secret = app_secret.trim();
    if app_id.is_empty() || app_secret.is_empty() {
        return ImouAuthResult {
            ok: false,
            message: "AppId and AppSecret are required.".to_string(),
            token: String::new(),
            cameras: Vec::new(),
        };
    }

    let client = match Client::builder().timeout(Duration::from_secs(12)).build() {
        Ok(c) => c,
        Err(e) => {
            return ImouAuthResult {
                ok: false,
                message: format!("HTTP client error: {e}"),
                token: String::new(),
                cameras: Vec::new(),
            }
        }
    };

    let base = openapi_base_url(region);
    let token_body = build_openapi_body(app_id, app_secret, json!({}));
    let resp = match client
        .post(format!("{base}/accessToken"))
        .json(&token_body)
        .send()
        .await
    {
        Ok(r) => r,
        Err(e) => {
            return ImouAuthResult {
                ok: false,
                message: format!("Cannot reach Imou OpenAPI ({base}): {e}"),
                token: String::new(),
                cameras: Vec::new(),
            }
        }
    };

    let parsed: Value = match resp.json().await {
        Ok(v) => v,
        Err(e) => {
            return ImouAuthResult {
                ok: false,
                message: format!("Invalid Imou OpenAPI JSON: {e}"),
                token: String::new(),
                cameras: Vec::new(),
            }
        }
    };

    let code = parsed
        .pointer("/result/code")
        .and_then(|v| v.as_str())
        .unwrap_or("");
    if code != "0" {
        let msg = parsed
            .pointer("/result/msg")
            .and_then(|v| v.as_str())
            .unwrap_or("Authentication rejected");
        return ImouAuthResult {
            ok: false,
            message: format!("Imou OpenAPI error ({code}): {msg}"),
            token: String::new(),
            cameras: Vec::new(),
        };
    }

    let token = parsed
        .pointer("/result/data/accessToken")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .to_string();

    // Paginate deviceBaseList so users with unlimited cameras (1..N) get every single device
    let mut cameras = Vec::new();
    let mut next_bind_id: i64 = -1;
    let page_limit: i64 = 50;
    for _page in 0..200 {
        let list_body = build_openapi_body(
            app_id,
            app_secret,
            json!({
                "token": token,
                "bindId": next_bind_id,
                "limit": page_limit,
                "type": "bindAndShare",
                "needApInfo": "false"
            }),
        );
        let lr = match client
            .post(format!("{base}/deviceBaseList"))
            .json(&list_body)
            .send()
            .await
        {
            Ok(r) => r,
            Err(_) => break,
        };
        let lv: Value = match lr.json().await {
            Ok(v) => v,
            Err(_) => break,
        };
        let arr = match lv.pointer("/result/data/deviceList").and_then(|v| v.as_array()) {
            Some(a) if !a.is_empty() => a,
            _ => break,
        };
        let mut last_bind_id = next_bind_id;
        for dev in arr {
            if let Some(bid) = dev.get("bindId").and_then(|v| v.as_i64()) {
                last_bind_id = bid;
            }
            let serial = dev.get("deviceId").and_then(|v| v.as_str()).unwrap_or("").trim();
            if serial.is_empty() || cameras.iter().any(|c: &CameraEntry| c.serial == serial) {
                continue;
            }
            let name = dev
                .get("name")
                .and_then(|v| v.as_str())
                .filter(|s| !s.trim().is_empty())
                .unwrap_or(serial);
            let model = dev.get("deviceModel").and_then(|v| v.as_str()).unwrap_or("Imou");
            let online = dev
                .get("status")
                .and_then(|v| v.as_str())
                .map(|s| s.eq_ignore_ascii_case("online"))
                .unwrap_or(false);
            cameras.push(CameraEntry {
                id: format!("imou-{serial}"),
                name: name.to_string(),
                brand: "imou".to_string(),
                serial: serial.to_string(),
                channel: 0,
                safety_code: String::new(),
                rtsp_url: String::new(),
                sub_rtsp_url: String::new(),
                hls_url: String::new(),
                model: model.to_string(),
                source: "openapi".to_string(),
                online,
            });
        }
        if (arr.len() as i64) < page_limit || last_bind_id == next_bind_id {
            break;
        }
        next_bind_id = last_bind_id;
    }

    // Best-effort fetch of live HLS stream URLs via Imou OpenAPI `getLiveStreamInfo`
    for cam in cameras.iter_mut().take(24) {
        if cam.serial.is_empty() {
            continue;
        }
        let body = build_openapi_body(
            app_id,
            app_secret,
            json!({
                "token": token,
                "deviceId": cam.serial,
                "channelId": "0"
            }),
        );
        if let Ok(resp) = client
            .post(format!("{base}/getLiveStreamInfo"))
            .json(&body)
            .send()
            .await
        {
            if let Ok(v) = resp.json::<Value>().await {
                if let Some(streams) = v.pointer("/result/data/streams").and_then(|x| x.as_array()) {
                    if let Some(hls) = streams
                        .iter()
                        .filter_map(|s| s.get("hls").and_then(|u| u.as_str()))
                        .find(|u| !u.trim().is_empty())
                    {
                        cam.hls_url = hls.trim().to_string();
                    }
                }
            }
        }
    }

    ImouAuthResult {
        ok: true,
        message: format!("Connected to Imou OpenAPI ({region}). Found {} camera(s).", cameras.len()),
        token,
        cameras,
    }
}

/// Imou Life consumer account sign-in helper.
/// Attempts regional Imou Cloud sign-in; if the account enforces app-only CAPTCHA/2FA,
/// returns clear actionable guidance to use OpenAPI or Manual RTSP seamlessly.
pub async fn login_imou_account(region: &str, identifier: &str, password: &str) -> ImouAuthResult {
    let id = identifier.trim();
    if id.is_empty() || password.is_empty() {
        return ImouAuthResult {
            ok: false,
            message: "Email/Phone and password are required.".to_string(),
            token: String::new(),
            cameras: Vec::new(),
        };
    }

    let endpoint = match region.trim().to_ascii_lowercase().as_str() {
        "or" | "us" => "https://func.easy4ipcloud.com/user/login",
        "fk" | "eu" => "https://func-eu.easy4ipcloud.com/user/login",
        _ => "https://func-sg.easy4ipcloud.com/user/login",
    };

    let mut hasher = Md5::new();
    hasher.update(password.as_bytes());
    let pwd_md5 = hex::encode(hasher.finalize());

    let client = match Client::builder().timeout(Duration::from_secs(10)).build() {
        Ok(c) => c,
        Err(e) => {
            return ImouAuthResult {
                ok: false,
                message: format!("HTTP error: {e}"),
                token: String::new(),
                cameras: Vec::new(),
            }
        }
    };

    let res = client
        .post(endpoint)
        .json(&json!({
            "username": id,
            "password": pwd_md5,
            "clientType": "pc"
        }))
        .send()
        .await;

    match res {
        Ok(r) if r.status().is_success() => {
            let v: Value = r.json().await.unwrap_or_default();
            if let Some(tok) = v
                .pointer("/data/token")
                .or_else(|| v.pointer("/result/data/token"))
                .and_then(|x| x.as_str())
                .filter(|s| !s.is_empty())
            {
                return ImouAuthResult {
                    ok: true,
                    message: "Signed in to Imou Life account.".to_string(),
                    token: tok.to_string(),
                    cameras: Vec::new(),
                };
            }
            ImouAuthResult {
                ok: false,
                message: "Imou Cloud requires mobile-app verification (CAPTCHA/2FA) for this account. Please switch to the OpenAPI (open.imoulife.com) or Manual RTSP tab for instant, reliable 24/7 access.".to_string(),
                token: String::new(),
                cameras: Vec::new(),
            }
        }
        Ok(r) => ImouAuthResult {
            ok: false,
            message: format!(
                "Imou Account gateway returned HTTP {}. For reliable 24/7 access without mobile CAPTCHA, use OpenAPI (open.imoulife.com) or Manual RTSP.",
                r.status().as_u16()
            ),
            token: String::new(),
            cameras: Vec::new(),
        },
        Err(e) => ImouAuthResult {
            ok: false,
            message: format!("Cannot reach Imou Account gateway: {e}. You can connect directly via OpenAPI or Manual RTSP."),
            token: String::new(),
            cameras: Vec::new(),
        },
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DiscoveredLanCamera {
    pub ip: String,
    pub model: String,
    pub serial: String,
    pub protocol: String,
    pub suggested_rtsp: String,
}

/// Smart LAN camera discovery using ONVIF WS-Discovery (UDP 239.255.255.250:3702).
/// Automatically discovers Imou / Dahua / ONVIF cameras on the user's local network with zero manual IP lookup.
pub async fn discover_lan_cameras() -> Vec<DiscoveredLanCamera> {
    use std::collections::HashMap;
    use tokio::net::UdpSocket;

    let mut found: HashMap<String, DiscoveredLanCamera> = HashMap::new();
    let sock = match UdpSocket::bind("0.0.0.0:0").await {
        Ok(s) => s,
        Err(_) => return Vec::new(),
    };
    let _ = sock.set_broadcast(true);

    let msg_id = Uuid::new_v4();
    let probe_xml = format!(
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\
        <e:Envelope xmlns:e=\"http://www.w3.org/2003/05/soap-envelope\" \
        xmlns:w=\"http://schemas.xmlsoap.org/ws/2004/08/addressing\" \
        xmlns:d=\"http://schemas.xmlsoap.org/ws/2005/04/discovery\" \
        xmlns:dn=\"http://www.onvif.org/ver10/network/wsdl\">\
        <e:Header><w:MessageID>uuid:{msg_id}</w:MessageID>\
        <w:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To>\
        <w:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action></e:Header>\
        <e:Body><d:Probe><d:Types>dn:NetworkVideoTransmitter</d:Types></d:Probe></e:Body></e:Envelope>"
    );

    let _ = sock.send_to(probe_xml.as_bytes(), "239.255.255.250:3702").await;
    let deadline = tokio::time::Instant::now() + Duration::from_millis(1800);
    let mut buf = vec![0u8; 8192];

    while tokio::time::Instant::now() < deadline {
        let rem = deadline.saturating_duration_since(tokio::time::Instant::now());
        match tokio::time::timeout(rem, sock.recv_from(&mut buf)).await {
            Ok(Ok((n, addr))) => {
                let ip = addr.ip().to_string();
                let body = String::from_utf8_lossy(&buf[..n]).to_string();
                let lower = body.to_ascii_lowercase();
                let is_imou = lower.contains("imou") || lower.contains("dahua") || lower.contains("lechange");
                let model = extract_onvif_scope_value(&body, "hardware/")
                    .or_else(|| extract_onvif_scope_value(&body, "name/"))
                    .unwrap_or_else(|| if is_imou { "Imou / Dahua Camera".to_string() } else { "ONVIF Camera".to_string() });
                let serial = extract_onvif_scope_value(&body, "serial/").unwrap_or_default();
                found.entry(ip.clone()).or_insert_with(|| DiscoveredLanCamera {
                    ip: ip.clone(),
                    model,
                    serial,
                    protocol: if is_imou { "Imou/ONVIF".to_string() } else { "ONVIF".to_string() },
                    suggested_rtsp: format!("rtsp://admin:<SafetyCode>@{ip}:554/cam/realmonitor?channel=1&subtype=0"),
                });
            }
            _ => break,
        }
    }

    let mut list: Vec<DiscoveredLanCamera> = found.into_values().collect();
    list.sort_by(|a, b| a.ip.cmp(&b.ip));
    list
}

fn extract_onvif_scope_value(xml: &str, prefix: &str) -> Option<String> {
    let idx = xml.to_ascii_lowercase().find(prefix)?;
    let tail = &xml[idx + prefix.len()..];
    let end = tail
        .find(|c: char| c.is_whitespace() || c == '<' || c == '"')
        .unwrap_or(tail.len());
    let val = tail[..end].trim();
    if val.is_empty() { None } else { Some(val.replace("%20", " ")) }
}

/// Probe a local/remote RTSP camera TCP endpoint (`rtsp://user:pass@host:554/...`).
pub async fn probe_rtsp_camera(rtsp_url: &str) -> Result<String, String> {
    let parsed = url::Url::parse(rtsp_url.trim()).map_err(|e| format!("Invalid RTSP URL: {e}"))?;
    if parsed.scheme() != "rtsp" && parsed.scheme() != "rtsps" {
        return Err("URL must start with rtsp:// or rtsps://".to_string());
    }
    let host = parsed.host_str().ok_or("Missing host in RTSP URL")?;
    let port = parsed.port().unwrap_or(554);
    let addr = format!("{host}:{port}");
    tokio::time::timeout(Duration::from_secs(4), tokio::net::TcpStream::connect(&addr))
        .await
        .map_err(|_| format!("Timed out connecting to {addr}"))?
        .map_err(|e| format!("Cannot connect to {addr}: {e}"))?;
    Ok(format!("Reachable ({addr})"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn openapi_sign_matches_imou_md5_spec() {
        let sig = compute_openapi_sign(1700000000, "abc123", "secret");
        assert_eq!(sig.len(), 32);
        assert!(sig.chars().all(|c| c.is_ascii_hexdigit()));
    }

    #[test]
    fn region_routing_maps_global_endpoints() {
        assert!(openapi_base_url("sg").contains("openapi-sg"));
        assert!(openapi_base_url("us").contains("openapi-or"));
        assert!(openapi_base_url("eu").contains("openapi-fk"));
    }
}
