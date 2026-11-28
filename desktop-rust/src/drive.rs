use crate::config::DriveConfig;
use chrono::Utc;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use url::Url;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DriveFileItem {
    pub id: String,
    pub name: String,
    pub size_bytes: u64,
    pub modified_time: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DriveQuotaInfo {
    pub limit_bytes: u64,
    pub usage_bytes: u64,
    pub usage_percent: f64,
    pub needs_cleanup: bool,
    pub threshold_percent: f64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DriveCleanupResult {
    pub ok: bool,
    pub deleted_count: usize,
    pub reclaimed_bytes: u64,
    pub message: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DriveOAuthOutcome {
    pub ok: bool,
    pub message: String,
    pub refresh_token: String,
    pub access_token: String,
    pub token_expiry_ms: i64,
    pub folder_id: String,
}

/// Interactive Google Drive OAuth2 browser loopback login.
/// Uses the user's own free Google Cloud OAuth Client ID & Secret (zero shared quota limits).
pub async fn start_drive_oauth_loopback(
    client_id: &str,
    client_secret: &str,
    folder_name: &str,
) -> DriveOAuthOutcome {
    let cid = client_id.trim();
    let csec = client_secret.trim();
    if cid.is_empty() || csec.is_empty() {
        return DriveOAuthOutcome {
            ok: false,
            message: "Google OAuth Client ID and Client Secret are required.".to_string(),
            refresh_token: String::new(),
            access_token: String::new(),
            token_expiry_ms: 0,
            folder_id: String::new(),
        };
    }

    let listener = match TcpListener::bind("127.0.0.1:0").await {
        Ok(l) => l,
        Err(e) => {
            return DriveOAuthOutcome {
                ok: false,
                message: format!("Failed to bind local OAuth callback port: {e}"),
                refresh_token: String::new(),
                access_token: String::new(),
                token_expiry_ms: 0,
                folder_id: String::new(),
            }
        }
    };
    let port = listener.local_addr().map(|a| a.port()).unwrap_or(0);
    let redirect_uri = format!("http://127.0.0.1:{port}/oauth/callback");
    let expected_state = uuid::Uuid::new_v4().simple().to_string();

    let mut auth_url = Url::parse("https://accounts.google.com/o/oauth2/v2/auth").unwrap();
    auth_url
        .query_pairs_mut()
        .append_pair("client_id", cid)
        .append_pair("redirect_uri", &redirect_uri)
        .append_pair("response_type", "code")
        .append_pair("scope", "https://www.googleapis.com/auth/drive")
        .append_pair("access_type", "offline")
        .append_pair("prompt", "consent")
        .append_pair("state", &expected_state);

    if let Err(e) = open::that(auth_url.as_str()) {
        return DriveOAuthOutcome {
            ok: false,
            message: format!("Could not open browser for Google Sign-In: {e}"),
            refresh_token: String::new(),
            access_token: String::new(),
            token_expiry_ms: 0,
            folder_id: String::new(),
        };
    }

    // Loop accept() so browser preconnects or /favicon.ico requests don't abort the OAuth callback
    let deadline = tokio::time::Instant::now() + Duration::from_secs(180);
    let mut code = String::new();
    let mut state_ok = false;
    while tokio::time::Instant::now() < deadline {
        let rem = deadline.saturating_duration_since(tokio::time::Instant::now());
        let (mut stream, _) = match tokio::time::timeout(rem, listener.accept()).await {
            Ok(Ok(pair)) => pair,
            _ => break,
        };
        let mut buf = vec![0u8; 4096];
        let n = tokio::time::timeout(Duration::from_secs(3), stream.read(&mut buf))
            .await
            .ok()
            .and_then(|r| r.ok())
            .unwrap_or(0);
        if n == 0 {
            continue;
        }
        let req_text = String::from_utf8_lossy(&buf[..n]);
        let first_line = req_text.lines().next().unwrap_or("");
        let req_target = first_line.split_whitespace().nth(1).unwrap_or("/");
        if !req_target.starts_with("/oauth/callback") {
            let _ = stream
                .write_all(b"HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n")
                .await;
            continue;
        }
        let parsed_cb = Url::parse(&format!("http://127.0.0.1{req_target}")).ok();
        code = parsed_cb
            .as_ref()
            .and_then(|u| u.query_pairs().find(|(k, _)| k == "code").map(|(_, v)| v.to_string()))
            .unwrap_or_default();
        let cb_state = parsed_cb
            .as_ref()
            .and_then(|u| u.query_pairs().find(|(k, _)| k == "state").map(|(_, v)| v.to_string()))
            .unwrap_or_default();
        state_ok = !code.is_empty() && cb_state == expected_state;

        let html_resp = if state_ok {
            "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n<html><body style='font-family:sans-serif;text-align:center;padding:48px'><h2>Google Drive Connected!</h2><p>You can close this tab and return to Imou Cloud Studio.</p></body></html>"
        } else {
            "HTTP/1.1 400 Bad Request\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n<html><body style='font-family:sans-serif;text-align:center;padding:48px'><h2>Sign-In Cancelled or Invalid State</h2><p>Return to Imou Cloud Studio to try again.</p></body></html>"
        };
        let _ = stream.write_all(html_resp.as_bytes()).await;
        break;
    }

    if !state_ok || code.is_empty() {
        return DriveOAuthOutcome {
            ok: false,
            message: "Google Sign-In was cancelled, timed out, or failed CSRF state verification.".to_string(),
            refresh_token: String::new(),
            access_token: String::new(),
            token_expiry_ms: 0,
            folder_id: String::new(),
        };
    }

    let client = Client::builder().timeout(Duration::from_secs(15)).build().unwrap();
    let token_res = client
        .post("https://oauth2.googleapis.com/token")
        .form(&[
            ("code", code.as_str()),
            ("client_id", cid),
            ("client_secret", csec),
            ("redirect_uri", redirect_uri.as_str()),
            ("grant_type", "authorization_code"),
        ])
        .send()
        .await;

    let tok_json: Value = match token_res {
        Ok(r) if r.status().is_success() => r.json().await.unwrap_or_default(),
        Ok(r) => {
            return DriveOAuthOutcome {
                ok: false,
                message: format!("Google token exchange failed (HTTP {}).", r.status().as_u16()),
                refresh_token: String::new(),
                access_token: String::new(),
                token_expiry_ms: 0,
                folder_id: String::new(),
            }
        }
        Err(e) => {
            return DriveOAuthOutcome {
                ok: false,
                message: format!("Token exchange network error: {e}"),
                refresh_token: String::new(),
                access_token: String::new(),
                token_expiry_ms: 0,
                folder_id: String::new(),
            }
        }
    };

    let access_token = tok_json.get("access_token").and_then(|v| v.as_str()).unwrap_or("").to_string();
    let refresh_token = tok_json.get("refresh_token").and_then(|v| v.as_str()).unwrap_or("").to_string();
    let expires_in = tok_json.get("expires_in").and_then(|v| v.as_i64()).unwrap_or(3600);
    let expiry_ms = Utc::now().timestamp_millis() + expires_in * 1000;

    let folder_id = ensure_drive_folder(&client, &access_token, folder_name).await.unwrap_or_default();

    DriveOAuthOutcome {
        ok: !access_token.is_empty(),
        message: "Connected to Google Drive successfully!".to_string(),
        refresh_token,
        access_token,
        token_expiry_ms: expiry_ms,
        folder_id,
    }
}

pub fn rclone_drive_conf_path() -> std::path::PathBuf {
    crate::config::app_data_dir().join("rclone_drive.conf")
}

/// 1-Click Google Drive Sign-In using bundled `rclone authorize "drive"` (zero Client ID/Secret needed).
pub async fn start_drive_1click_rclone(folder_name: &str) -> DriveOAuthOutcome {
    let (access_token, refresh_token, exp_ms) = match crate::sidecar::run_rclone_drive_authorize().await {
        Ok(t) => t,
        Err(msg) => {
            return DriveOAuthOutcome {
                ok: false,
                message: msg,
                refresh_token: String::new(),
                access_token: String::new(),
                token_expiry_ms: 0,
                folder_id: String::new(),
            };
        }
    };

    // Persist managed rclone_drive.conf so token auto-refresh works seamlessly without user Client ID
    let expiry_iso = chrono::DateTime::from_timestamp_millis(exp_ms)
        .unwrap_or_else(Utc::now)
        .to_rfc3339();
    let tok_json = serde_json::json!({
        "access_token": access_token,
        "token_type": "Bearer",
        "refresh_token": refresh_token,
        "expiry": expiry_iso
    });
    let conf_text = format!("[gdrive]\ntype = drive\nscope = drive\ntoken = {}\n", tok_json);
    let _ = tokio::fs::write(rclone_drive_conf_path(), conf_text).await;

    let client = Client::builder().timeout(Duration::from_secs(15)).build().unwrap();
    let folder_id = ensure_drive_folder(&client, &access_token, folder_name)
        .await
        .unwrap_or_default();

    DriveOAuthOutcome {
        ok: !access_token.is_empty(),
        message: "Connected to Google Drive (1-Click Sign-In)!".to_string(),
        refresh_token,
        access_token,
        token_expiry_ms: exp_ms,
        folder_id,
    }
}

pub async fn refresh_access_token(cfg: &DriveConfig) -> Result<(String, i64), String> {
    if !cfg.access_token.is_empty() && Utc::now().timestamp_millis() < cfg.token_expiry_ms - 120_000 {
        return Ok((cfg.access_token.clone(), cfg.token_expiry_ms));
    }
    // If user signed in via 1-Click rclone OAuth (no custom Client ID), refresh via managed rclone_drive.conf
    if cfg.client_id.trim().is_empty() {
        let conf_path = rclone_drive_conf_path();
        if conf_path.is_file() {
            if let Some(rc_exe) = crate::sidecar::resolve_binary("rclone") {
                let mut cmd = tokio::process::Command::new(rc_exe);
                #[cfg(windows)]
                cmd.creation_flags(0x0800_0000);
                cmd.kill_on_drop(true);
                let _ = tokio::time::timeout(
                    Duration::from_secs(15),
                    cmd.args(["--config"])
                        .arg(&conf_path)
                        .args(["about", "gdrive:", "--json"])
                        .output(),
                )
                .await;
                if let Ok(raw) = tokio::fs::read_to_string(&conf_path).await {
                    for line in raw.lines() {
                        if let Some((k, v)) = line.split_once('=') {
                            if k.trim() == "token" {
                                if let Ok(jv) = serde_json::from_str::<Value>(v.trim()) {
                                    if let Some(at) = jv.get("access_token").and_then(|x| x.as_str()) {
                                        if !at.is_empty() {
                                            let exp = Utc::now().timestamp_millis() + 3300 * 1000;
                                            return Ok((at.to_string(), exp));
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return Err("Google Drive credentials not configured. Click 'Sign In with Google'.".to_string());
    }
    if cfg.refresh_token.is_empty() {
        return Err("Google Drive refresh token missing.".to_string());
    }
    let client = Client::builder().timeout(Duration::from_secs(12)).build().map_err(|e| e.to_string())?;
    let resp = client
        .post("https://oauth2.googleapis.com/token")
        .form(&[
            ("grant_type", "refresh_token"),
            ("refresh_token", cfg.refresh_token.as_str()),
            ("client_id", cfg.client_id.as_str()),
            ("client_secret", cfg.client_secret.as_str()),
        ])
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("OAuth refresh failed (HTTP {})", resp.status().as_u16()));
    }
    let j: Value = resp.json().await.map_err(|e| e.to_string())?;
    let at = j.get("access_token").and_then(|v| v.as_str()).unwrap_or("").to_string();
    let exp = Utc::now().timestamp_millis() + j.get("expires_in").and_then(|v| v.as_i64()).unwrap_or(3600) * 1000;
    if at.is_empty() {
        return Err("Empty access_token in OAuth response".to_string());
    }
    Ok((at, exp))
}

pub async fn ensure_drive_child_folder(
    client: &Client,
    access_token: &str,
    parent_id: Option<&str>,
    folder_name: &str,
) -> Result<String, String> {
    let clean_name: String = folder_name
        .trim()
        .replace('\'', "")
        .replace('/', "-")
        .replace('\\', "-");
    let clean_name = if clean_name.is_empty() {
        "ImouCloudStudio".to_string()
    } else {
        clean_name
    };
    let parent_clause = match parent_id.map(|s| s.trim()).filter(|s| !s.is_empty()) {
        Some(pid) => format!("'{pid}' in parents and "),
        None => String::new(),
    };
    let q = format!(
        "{parent_clause}mimeType='application/vnd.google-apps.folder' and name='{clean_name}' and trashed=false"
    );
    let resp = client
        .get("https://www.googleapis.com/drive/v3/files")
        .bearer_auth(access_token)
        .query(&[
            ("q", q.as_str()),
            ("fields", "files(id,name)"),
            ("pageSize", "1"),
            ("supportsAllDrives", "true"),
            ("includeItemsFromAllDrives", "true"),
        ])
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if resp.status().is_success() {
        let v: Value = resp.json().await.unwrap_or_default();
        if let Some(id) = v.pointer("/files/0/id").and_then(|x| x.as_str()) {
            return Ok(id.to_string());
        }
    }
    let body = match parent_id.map(|s| s.trim()).filter(|s| !s.is_empty()) {
        Some(pid) => serde_json::json!({
            "name": clean_name,
            "mimeType": "application/vnd.google-apps.folder",
            "parents": [pid]
        }),
        None => serde_json::json!({
            "name": clean_name,
            "mimeType": "application/vnd.google-apps.folder"
        }),
    };
    let created = client
        .post("https://www.googleapis.com/drive/v3/files?supportsAllDrives=true")
        .bearer_auth(access_token)
        .json(&body)
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !created.status().is_success() {
        return Err(format!("Create folder '{clean_name}' HTTP {}", created.status().as_u16()));
    }
    let cv: Value = created.json().await.unwrap_or_default();
    cv.get("id")
        .and_then(|x| x.as_str())
        .map(|s| s.to_string())
        .filter(|s| !s.is_empty())
        .ok_or_else(|| format!("Missing folder id for '{clean_name}'"))
}

/// Automatically ensures organized Drive archive hierarchy:
/// `<root_folder_name> / <cam_name> / <YYYY-MM-DD>` and returns `(root_id, day_folder_id)`.
pub async fn ensure_archive_folder_tree(
    access_token: &str,
    root_folder_name: &str,
    existing_root_id: &str,
    cam_name: &str,
    date_ymd: &str,
) -> Result<(String, String), String> {
    let client = Client::builder()
        .timeout(Duration::from_secs(15))
        .build()
        .map_err(|e| e.to_string())?;
    let root_id = if !existing_root_id.trim().is_empty() {
        existing_root_id.trim().to_string()
    } else {
        ensure_drive_child_folder(&client, access_token, None, root_folder_name).await?
    };
    let cam_folder = if cam_name.trim().is_empty() { "Camera" } else { cam_name.trim() };
    let cam_id = ensure_drive_child_folder(&client, access_token, Some(&root_id), cam_folder).await?;
    let day_folder = if date_ymd.trim().is_empty() {
        Utc::now().format("%Y-%m-%d").to_string()
    } else {
        date_ymd.trim().to_string()
    };
    let day_id = ensure_drive_child_folder(&client, access_token, Some(&cam_id), &day_folder).await?;
    Ok((root_id, day_id))
}

async fn ensure_drive_folder(client: &Client, access_token: &str, folder_name: &str) -> Result<String, String> {
    ensure_drive_child_folder(client, access_token, None, folder_name).await
}

pub async fn list_archived_mp4s(cfg: &DriveConfig) -> Result<Vec<DriveFileItem>, String> {
    list_archived_mp4s_paginated(cfg, 2).await
}

/// Paginated Google Drive MP4 listing (`nextPageToken`) so cleanup never misses older files beyond 100 items.
pub async fn list_archived_mp4s_paginated(cfg: &DriveConfig, max_pages: usize) -> Result<Vec<DriveFileItem>, String> {
    let (token, _) = refresh_access_token(cfg).await?;
    let client = Client::builder().timeout(Duration::from_secs(15)).build().map_err(|e| e.to_string())?;
    let safe_folder = cfg.folder_id.trim().replace('\'', "");
    let q = if !safe_folder.is_empty() {
        format!("'{safe_folder}' in parents and mimeType='video/mp4' and trashed=false")
    } else {
        "mimeType='video/mp4' and trashed=false".to_string()
    };
    let mut out = Vec::new();
    let mut page_token = String::new();
    for _ in 0..max_pages.max(1) {
        let mut params: Vec<(&str, &str)> = vec![
            ("q", q.as_str()),
            ("orderBy", "modifiedTime desc"),
            ("pageSize", "100"),
            ("fields", "nextPageToken,files(id,name,size,modifiedTime)"),
            ("supportsAllDrives", "true"),
            ("includeItemsFromAllDrives", "true"),
        ];
        if !page_token.is_empty() {
            params.push(("pageToken", page_token.as_str()));
        }
        let resp = client
            .get("https://www.googleapis.com/drive/v3/files")
            .bearer_auth(&token)
            .query(&params)
            .send()
            .await
            .map_err(|e| e.to_string())?;
        if !resp.status().is_success() {
            return Err(format!("Drive list failed (HTTP {})", resp.status().as_u16()));
        }
        let j: Value = resp.json().await.map_err(|e| e.to_string())?;
        if let Some(arr) = j.get("files").and_then(|v| v.as_array()) {
            for f in arr {
                let id = f.get("id").and_then(|v| v.as_str()).unwrap_or("").to_string();
                let name = f.get("name").and_then(|v| v.as_str()).unwrap_or("").to_string();
                let size_bytes = f
                    .get("size")
                    .and_then(|v| v.as_str())
                    .and_then(|s| s.parse::<u64>().ok())
                    .unwrap_or(0);
                let modified_time = f.get("modifiedTime").and_then(|v| v.as_str()).unwrap_or("").to_string();
                if !id.is_empty() {
                    out.push(DriveFileItem { id, name, size_bytes, modified_time });
                }
            }
        }
        match j.get("nextPageToken").and_then(|v| v.as_str()).filter(|s| !s.is_empty()) {
            Some(tok) => page_token = tok.to_string(),
            None => break,
        }
    }
    Ok(out)
}

/// Query Google Drive storage quota and flag `needs_cleanup = true` when usage >= 80%.
pub async fn get_drive_quota(cfg: &DriveConfig) -> Result<DriveQuotaInfo, String> {
    let (token, _) = refresh_access_token(cfg).await?;
    let client = Client::builder().timeout(Duration::from_secs(12)).build().map_err(|e| e.to_string())?;
    let resp = client
        .get("https://www.googleapis.com/drive/v3/about")
        .bearer_auth(&token)
        .query(&[("fields", "storageQuota(limit,usage)")])
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("Drive quota check failed (HTTP {})", resp.status().as_u16()));
    }
    let j: Value = resp.json().await.map_err(|e| e.to_string())?;
    let limit = j
        .pointer("/storageQuota/limit")
        .and_then(|v| v.as_str())
        .and_then(|s| s.parse::<u64>().ok())
        .unwrap_or(0);
    let usage = j
        .pointer("/storageQuota/usage")
        .and_then(|v| v.as_str())
        .and_then(|s| s.parse::<u64>().ok())
        .unwrap_or(0);
    let pct = if limit > 0 { (usage as f64 / limit as f64) * 100.0 } else { 0.0 };
    Ok(DriveQuotaInfo {
        limit_bytes: limit,
        usage_bytes: usage,
        usage_percent: (pct * 10.0).round() / 10.0,
        needs_cleanup: pct >= 80.0,
        threshold_percent: 80.0,
    })
}

/// Permanently delete archived MP4 files matching either a specific date (`YYYY-MM-DD`)
/// or older than `older_than_days` so Google Drive quota is reclaimed immediately.
pub async fn cleanup_drive_files(
    cfg: &DriveConfig,
    target_date_ymd: Option<&str>,
    older_than_days: Option<i64>,
) -> Result<DriveCleanupResult, String> {
    let (token, _) = refresh_access_token(cfg).await?;
    let files = list_archived_mp4s_paginated(cfg, 20).await?;
    let cutoff = older_than_days.map(|d| Utc::now() - chrono::Duration::days(d.max(1)));
    let date_filter = target_date_ymd.map(|s| s.trim().to_string()).filter(|s| !s.is_empty());

    let to_delete: Vec<DriveFileItem> = files
        .into_iter()
        .filter(|f| {
            if let Some(ref ymd) = date_filter {
                return f.modified_time.starts_with(ymd) || f.name.contains(ymd);
            }
            if let Some(cut) = cutoff {
                if let Ok(dt) = chrono::DateTime::parse_from_rfc3339(&f.modified_time) {
                    return dt.with_timezone(&Utc) < cut;
                }
            }
            false
        })
        .collect();

    let client = Client::builder().timeout(Duration::from_secs(15)).build().map_err(|e| e.to_string())?;
    let mut deleted_count = 0usize;
    let mut reclaimed_bytes = 0u64;
    for item in to_delete {
        let url = format!("https://www.googleapis.com/drive/v3/files/{}?supportsAllDrives=true", item.id);
        if let Ok(r) = client.delete(&url).bearer_auth(&token).send().await {
            if r.status().is_success() || r.status().as_u16() == 404 {
                deleted_count += 1;
                reclaimed_bytes += item.size_bytes;
            }
        }
    }
    let reclaimed_mb = (reclaimed_bytes as f64) / (1024.0 * 1024.0);
    Ok(DriveCleanupResult {
        ok: true,
        deleted_count,
        reclaimed_bytes,
        message: format!("Deleted {deleted_count} file(s), freed {reclaimed_mb:.1} MB."),
    })
}

/// Parse an existing `rclone.conf` snippet to extract client_id, client_secret, and refresh_token.
pub fn parse_rclone_conf_snippet(raw: &str) -> Result<(String, String, String), String> {
    let mut client_id = String::new();
    let mut client_secret = String::new();
    let mut refresh_token = String::new();
    for line in raw.lines() {
        if let Some((k, v)) = line.split_once('=') {
            let key = k.trim().to_ascii_lowercase();
            let val = v.trim();
            match key.as_str() {
                "client_id" => client_id = val.to_string(),
                "client_secret" => client_secret = val.to_string(),
                "token" if val.starts_with('{') => {
                    if let Ok(tok) = serde_json::from_str::<Value>(val) {
                        if let Some(rt) = tok.get("refresh_token").and_then(|x| x.as_str()) {
                            refresh_token = rt.to_string();
                        }
                    }
                }
                _ => {}
            }
        }
    }
    if refresh_token.is_empty() {
        return Err("No refresh_token found in rclone.conf snippet.".to_string());
    }
    Ok((client_id, client_secret, refresh_token))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_rclone_conf_token_cleanly() {
        let sample = "[gdrive]\ntype = drive\nclient_id = cid-123\nclient_secret = sec-456\ntoken = {\"refresh_token\":\"rt-789\"}\n";
        let (cid, csec, rt) = parse_rclone_conf_snippet(sample).unwrap();
        assert_eq!(cid, "cid-123");
        assert_eq!(csec, "sec-456");
        assert_eq!(rt, "rt-789");
    }
}
