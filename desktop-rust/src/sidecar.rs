use crate::config::app_data_dir;
use serde::{Deserialize, Serialize};
use std::path::PathBuf;
use std::process::Stdio;
use tokio::process::Command;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SidecarStatus {
    pub ffmpeg_found: bool,
    pub ffmpeg_path: String,
    pub rclone_found: bool,
    pub rclone_path: String,
    pub go2rtc_found: bool,
    pub go2rtc_path: String,
}

fn exe_bin_dir() -> Option<PathBuf> {
    std::env::current_exe()
        .ok()
        .and_then(|p| p.parent().map(|d| d.join("bin")))
}

pub fn local_bin_dir() -> PathBuf {
    let dir = app_data_dir().join("bin");
    let _ = std::fs::create_dir_all(&dir);
    dir
}

/// Resolve a bundled or system binary (`ffmpeg` or `rclone`).
/// Priority:
/// 1. `<exe_dir>/bin/<name>` (All-in-One installer bundle)
/// 2. `<AppData>/bin/<name>` (1-click auto-downloaded runtime)
/// 3. System `PATH`
pub fn resolve_binary(base_name: &str) -> Option<PathBuf> {
    let exe_name = if cfg!(windows) {
        format!("{base_name}.exe")
    } else {
        base_name.to_string()
    };

    if let Some(edir) = exe_bin_dir() {
        let p = edir.join(&exe_name);
        if p.is_file() {
            return Some(p);
        }
    }

    let local = local_bin_dir().join(&exe_name);
    if local.is_file() {
        return Some(local);
    }

    // Check PATH by invoking `--version` / `-version`
    let ver_arg = if base_name == "ffmpeg" { "-version" } else { "version" };
    let mut cmd = std::process::Command::new(&exe_name);
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(0x0800_0000);
    }
    if cmd
        .arg(ver_arg)
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status()
        .map(|s| s.success())
        .unwrap_or(false)
    {
        return Some(PathBuf::from(exe_name));
    }
    None
}

pub fn ffmpeg_bin() -> PathBuf {
    resolve_binary("ffmpeg").unwrap_or_else(|| PathBuf::from(if cfg!(windows) { "ffmpeg.exe" } else { "ffmpeg" }))
}

pub fn rclone_bin() -> PathBuf {
    resolve_binary("rclone").unwrap_or_else(|| PathBuf::from(if cfg!(windows) { "rclone.exe" } else { "rclone" }))
}

pub fn get_sidecar_status() -> SidecarStatus {
    let ff = resolve_binary("ffmpeg");
    let rc = resolve_binary("rclone");
    let g2 = resolve_binary("go2rtc");
    SidecarStatus {
        ffmpeg_found: ff.is_some(),
        ffmpeg_path: ff.map(|p| p.to_string_lossy().to_string()).unwrap_or_default(),
        rclone_found: rc.is_some(),
        rclone_path: rc.map(|p| p.to_string_lossy().to_string()).unwrap_or_default(),
        go2rtc_found: g2.is_some(),
        go2rtc_path: g2.map(|p| p.to_string_lossy().to_string()).unwrap_or_default(),
    }
}

/// 1-click Google Drive OAuth using bundled `rclone authorize "drive"` (uses rclone's Google-verified
/// Desktop OAuth client — zero Client ID / Client Secret required from the end user!).
pub async fn run_rclone_drive_authorize() -> Result<(String, String, i64), String> {
    let Some(rclone_exe) = resolve_binary("rclone") else {
        return Err("Bundled rclone runtime not found. Click 'Install Runtime (FFmpeg + rclone)' or use Advanced OAuth Client ID.".to_string());
    };

    let mut cmd = Command::new(&rclone_exe);
    #[cfg(windows)]
    cmd.creation_flags(0x0800_0000);
    cmd.kill_on_drop(true);
    let out = tokio::time::timeout(
        std::time::Duration::from_secs(180),
        cmd.args(["authorize", "drive"]).output(),
    )
    .await
    .map_err(|_| "Google Sign-In timed out after 3 minutes.".to_string())?
    .map_err(|e| format!("Failed launching rclone authorize: {e}"))?;

    let stdout = String::from_utf8_lossy(&out.stdout);
    let stderr = String::from_utf8_lossy(&out.stderr);
    let combined = format!("{stdout}\n{stderr}");

    // rclone outputs token JSON between `--->` and `<---End paste` or standalone JSON containing `access_token`
    let json_str = extract_token_json(&combined)
        .ok_or_else(|| "Google Sign-In was cancelled or did not return an OAuth token.".to_string())?;
    let val: serde_json::Value = serde_json::from_str(&json_str)
        .map_err(|e| format!("Failed parsing OAuth token JSON: {e}"))?;

    let access_token = val
        .get("access_token")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .to_string();
    let refresh_token = val
        .get("refresh_token")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .to_string();
    if access_token.is_empty() && refresh_token.is_empty() {
        return Err("OAuth response did not include tokens.".to_string());
    }
    let exp_ms = chrono::Utc::now().timestamp_millis() + 3500 * 1000;
    Ok((access_token, refresh_token, exp_ms))
}

/// Parse rclone authorize output to extract the `{"access_token":...}` JSON block.
pub fn extract_token_json(text: &str) -> Option<String> {
    for line in text.lines() {
        let trimmed = line.trim();
        if trimmed.starts_with('{') && trimmed.ends_with('}') && trimmed.contains("access_token") {
            return Some(trimmed.to_string());
        }
    }
    let start = text.find("{\"access_token\"")?;
    let tail = &text[start..];
    let end = tail.find('}')?;
    Some(tail[..=end].to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn extracts_rclone_authorize_token_json() {
        let sample = "Paste the following into your remote machine --->\n{\"access_token\":\"ya29.abc\",\"token_type\":\"Bearer\",\"refresh_token\":\"1//xyz\",\"expiry\":\"2026-11-28T23:00:00Z\"}\n<---End paste\n";
        let extracted = extract_token_json(sample).unwrap();
        let v: serde_json::Value = serde_json::from_str(&extracted).unwrap();
        assert_eq!(v["access_token"], "ya29.abc");
        assert_eq!(v["refresh_token"], "1//xyz");
    }
}
