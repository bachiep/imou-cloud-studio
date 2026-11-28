# Changelog

All notable changes to **Imou Cloud Studio** (maintained by **pachipdz**) are documented in this file.

## [4.1.1] - 2026-11-29
### Organized Google Drive Auto-Folder Tree & Safe Tagging
- **Automatic Drive Folder Hierarchy (`drive.rs`, `upload_queue.rs`)**: Automatically creates and archives every recording into **`<RootFolder> / <CameraName> / <YYYY-MM-DD> / <segment>.mp4`** on Google Drive, auto-recovering `folder_id` if empty.
- **Safe `appProperties` Tagging**: Tags uploaded segments with `imouStudio=1`, `camId`, and `dateYmd` so vault listing and cleanup stay cleanly scoped.

## [4.1.0] - 2026-11-29
### Complete Zero-Friction UI/UX Redesign (PC + Android)
- **PC Studio Redesign**: Replaced the cluttered setup wall with a sleek **Left Icon Sidebar**, default **Live Camera Wall** (1/2x2/3x3/4x4), **1-Click Dark/Light Mode**, floating `+ Add Camera` modal with 1-tap Wi-Fi Scan, 1-click Google Drive card, circular accent color swatches, and collapsed Advanced settings.
- **Android Material 3 Redesign**: Opens directly to **Live** with a fixed **Bottom Navigation Bar** (`Live · 24h · Drive · Settings`), top `+ Add` quick modal, rounded pill inputs & elevated cards, dark cinema video stage, and 1-tap PC Host pairing.

## [4.0.0] - 2026-11-29
### Native Imou SDK Integration & Source-Available License
- **Bundled Native Imou ARM64 SDK (Android)**: Integrated native `libCommonSDK.so`, `libnetsdk.so`, `libhwdec.so`, `libCommonLog.so`, `libc++_shared.so` and JNI bindings (`com.iotcom.commonsdk.*`, `com.lc.common.*`) with `ImouNativeSdkHelper` runtime verification and 4KB page-aligned APK packaging (`ImouCloudStudio-Public.apk`, ~25 MB).
- **Updated License**: Replaced MIT with Source-Available / Non-Commercial License acknowledging third-party native Imou/Dahua SDK libraries and bundled open-source tools (`go2rtc`, `FFmpeg`, `rclone`), with 0% personal credentials committed.
- **All-in-One Windows Installer (`ImouCloudStudio-Setup-v4.0.0-x64.exe`)**: Bundles `imou-cloud-studio.exe` + `go2rtc.exe` + `ffmpeg.exe` + `rclone.exe` + `WebView2Loader.dll`.

## [3.0.0] - 2026-11-29
### Pro NVR Studio — Embedded `go2rtc` WebRTC (<0.3s) & Pro Android UI
- **Embedded `go2rtc` Engine (`go2rtc.rs`, `POST /api/v1/webrtc/:cam_id`)**: Bundled MIT-licensed `go2rtc` inside the All-in-One Windows Installer (`ImouCloudStudio-Setup-v3.0.0-x64.exe`) for **<0.3s WebRTC live streaming** (supporting H.264 + H.265/HEVC + audio + multi-brand RTSP/ONVIF) with automatic fMP4 fallback and single-ingest sharing.
- **Pro NVR Camera Wall (PC)**: Full-bleed dark 16:9 camera frames, live `● LIVE · WebRTC` badge, corner `[ ]` fullscreen toggle, automatic SD sub-stream switching in 3–4 column grids, and zero-leak `RTCPeerConnection` teardown on tab switch.
- **Pro Android UI (`v3.0.0`)**: Upgraded Live Tab with 2-column camera cards & dark 16:9 stage + fullscreen toggle, and added an interactive **Date Picker Dialog (Calendar)** on the 24h Timeline tab matching the personal edition's polish.

## [2.1.0] - 2026-11-28
### All-in-One Windows Installer & Real 1-Click Runtime
- **All-in-One Windows Installer (`ImouCloudStudio-Setup-v2.1.0-x64.exe`)**: Single self-extracting installer bundling `imou-cloud-studio.exe`, `WebView2Loader.dll`, `bin/ffmpeg.exe`, and `bin/rclone.exe`, automatically installing to `%LOCALAPPDATA%\ImouCloudStudio` and creating Desktop & Start Menu shortcuts.
- **Real 1-Click Google Drive Sign-In (`sidecar.rs`, `drive.rs`)**: Click **"Sign In with Google (1-Click)"** with ZERO Client ID / Client Secret required — uses bundled `rclone authorize "drive"` (Google-verified Desktop OAuth) with automatic token refresh via managed `rclone_drive.conf`. Custom Google Cloud Client ID remains available under *Advanced*.
- **Zero-PATH Bundled Sidecar Resolution (`sidecar.rs`)**: `media_proxy.rs` and `archiver.rs` automatically resolve bundled `<exe_dir>/bin/ffmpeg.exe` and `rclone.exe` so live fMP4/HLS streaming, snapshots, and 24/7 0-gap recording work immediately out of the box.
- **Imou OpenAPI Live Stream Resolution (`imou.rs`)**: Automatically fetches live stream URLs (`getLiveStreamInfo`) for OpenAPI-discovered cameras, and promotes Smart LAN ONVIF + Multi-Brand RTSP as the default connection flow.

## [2.0.1] - 2026-11-28
### Bug Fixes & Performance Polish
- **True Concurrent Upload Worker Pool (`upload_queue.rs`)**: Replaced per-iteration semaphore with a shared hardware-aware `Semaphore` + `in_flight` guard so multiple cameras upload to Google Drive concurrently without head-of-line blocking.
- **Zero-Truncation Local Staging VOD Streaming (`media_proxy.rs`)**: Upgraded `serve_local_mp4_range` to stream the exact requested byte range in 64 KiB chunks (`AsyncReadExt::take(len)`), fixing 4 MiB truncation on full `200 OK` requests and keeping RAM flat.
- **Live Camera Removal & Memory Bound (`archiver.rs`)**: Per-camera 0-gap FFmpeg workers immediately stop and reap FFmpeg when a camera is removed, and `seen_files` auto-prunes deleted staging paths for long-running 24/7 uptime.
- **Dual-Stream HD/SD Support (`media_proxy.rs`, `index.html`, `app.js`)**: Added `?quality=sub` routing on live fMP4/HLS endpoints + optional Sub-Stream RTSP input in PC Setup; 3-col & 4-col PC live grids automatically use SD sub-streams when configured.
- **Android PC Host 24h Timeline Scrubbing (`MainActivity.java`)**: Fixed `TimelineBarView` scrubbing to seek directly across synced PC Host `VodSegment` streams when paired (with seamless fallback to Standalone Drive).

## [2.0.0] - 2026-11-28
### Modular System Architecture Upgrade (PC Rust + Android)
- **EventBus & Real-Time SSE (`events.rs`, `GET /api/v1/events`)**: Added typed `SystemEvent` broadcast bus with recent history ring and Server-Sent Events streaming to PC UI & Android clients.
- **Unified Media Catalog (`catalog.rs`, `GET /api/v1/timeline`)**: Per-camera, per-date 24h segment index (`catalog.json`) with exact 48-slot (30-min) coverage and automatic Drive filename/timestamp sync.
- **Zero-Gap Continuous Segmenter & Disk-Backed Upload Queue (`archiver.rs`, `upload_queue.rs`)**: Replaced `-t 300` restarts with persistent FFmpeg `-f segment` (0-second recording gap), zero-RAM streaming Google Drive v3 resumable uploads (`64 KiB` disk chunks), exponential backoff retry (`15s..10m`), optional Local Disk / NAS copy (`local_archive_dir`), and FIFO staging cap (`max_staging_gb`) so recordings are never lost on network blips.
- **Camera Health Watchdog & Cooldown Notification Router (`watchdog.rs`, `notify_router.rs`)**: Per-camera `Online / Degraded / Offline` state machine with 45s lightweight TCP probes and deduplicated, cooldown-protected Telegram alerts (camera offline/online, Drive `>= 80%`, Drive auth errors).
- **Unified API v1 & Snapshot Endpoint (`media_proxy.rs`)**: Added `/api/v1/system/status`, `/api/v1/cameras/:id/snapshot.jpg` (5s RAM-cached JPEG), `/api/v1/timeline`, `/api/v1/timeline/dates`, `/api/v1/stream/vod/:segment_id` (zero-bandwidth local staging Range playback with Drive v3 CDN fallback), and `/api/v1/events` (SSE), preserving 100% backward compatibility with `/api/*`.
- **PC & Android v2.0 Client Integration (`HostV1Client.java`, `app.js`)**: Added 1-tap JSON pairing payload (Copy on PC → Auto-fill on Android), per-camera 24h timeline bar, live Queue & Watchdog status strip, and SSE activity feed.

## [1.3.0] - 2026-11-28
### Security & Reliability Hardening (Red-Team Audit Fixes)
- **Long-Session Drive Streaming Fix (PC & Android)**: Removed the 120s total HTTP timeout on Rust `media_proxy.rs` streaming client (kept 8s connect timeout) and switched both Rust & Android `DriveStreamProxy` to prioritize official Google Drive v3 `files/{id}?alt=media&supportsAllDrives=true` with `Authorization: Bearer` (fixing private Drive MP4 playback and rejecting `text/html` virus-scan pages).
- **Zero-Orphan FFmpeg Process Management (PC)**: Added Windows `CREATE_NO_WINDOW (0x0800_0000)`, `kill_on_drop(true)`, `-rw_timeout 15000000`, `tokio::select! { _ = tx.closed() }` disconnect teardown, and `child.wait().await` reaping across `api_live_fmp4`, `api_live_hls`, and `archiver.rs`. Also keyed staging MP4 filenames by `cam.id` instead of `cam.name`.
- **Auth & Secret Hardening (PC)**: Closed empty-token auth bypass in `is_authorized()`, added CORS headers (`with_cors`) on local proxy APIs, redacted RTSP passwords & stripped `safety_code` in `/api/cameras` and PC camera cards, and hardened Drive OAuth loopback with random CSRF `state` verification + `/favicon.ico` skip + full `drive` scope.
- **Full Paginated Drive Cleanup (PC & Android)**: Added `nextPageToken` pagination (`list_archived_mp4s_paginated` up to 2,000 files on PC; 1,500 files on Android) + explicit confirmation dialogs before deleting Drive videos or cameras.
- **Real 24h Timeline Scrubbing & Auto-Import (Android)**: Fixed `TimelineBarView` scroll interception (`requestDisallowInterceptTouchEvent`), parsed real `modifiedTime` timestamps into 30-min slots sorted chronologically, added `VideoView` `OnErrorListener`/`OnPreparedListener`, wired PC Host Pairing & Imou OpenAPI to auto-import discovered cameras into the Live tab, added OpenAPI region selector, and added 1-tap `rclone.conf` credential auto-fill.
- **PC UX Polish**: Displayed real local LAN pairing URL (`http://<lan-ip>:<port>`), merged Imou OpenAPI cameras by serial instead of overwriting manual RTSP cameras, stopped background `<video>` streams on tab switch, persisted `EN/VI` language in `config.json`, and added real `javac` Android compilation to GitHub Actions CI.

## [1.2.1] - 2026-11-28
### Fixed & Improved
- **Windows WebView2 Native Live Video (`/api/live/mp4/:cam_id`)**: Added low-latency fragmented MP4 (`frag_keyframe+empty_moov+default_base_moof`) live streaming so live cameras play natively in Windows WebView2/Chrome/Edge/Android with zero JS player dependencies.
- **UTF-8 BOM Resilience (`config.rs`)**: Strips leading UTF-8 BOM (`\u{feff}`) when loading `config.json` so Windows Notepad/PowerShell edits never reset user settings.
- **Real `>= 80%` Drive Storage Telegram Alert (`archiver.rs` + `telegram.rs`)**: Sends the actual storage percentage warning message instead of the generic test message.
- **Android Live Tab Camera Management**: Added long-press to remove cameras + persistent local keystore for seamless in-place APK upgrades.
- **Expanded Rust Unit Tests**: Added unit tests for BOM config parsing, hardware concurrency bounds, and HTTP token auth.

## [1.2.0] - 2026-11-28
### Added
- **Multi-Brand Camera Support (PC & Android)**: Built-in presets & RTSP/HLS ingestion for **Imou, Dahua, Hikvision, EZVIZ, TP-Link Tapo, Reolink, ONVIF, and go2rtc / MediaMTX** relays — unlimited cameras.
- **Single-Ingest On-Demand Live HLS Proxy (Rust)**: `/api/live/hls/:cam_id/index.m3u8` remuxes RTSP (`-c:v copy`, 0% video transcode CPU, auto-stops after 60s idle) so PC Live Grid (`1 | 2 | 3 | 4` columns + corner fullscreen `[ ]`) and paired Android devices share one camera connection cleanly.
- **Full 4-Tab Android Public App**: Upgraded to **Live | 24h Timeline (`TimelineBarView` with clustered event dots underneath) | Drive Vault (`>=80%` cleanup + 8-row pagination) | Setup & Personalization** (custom Workspace Name + Theme Accent Color).
- **Workspace Personalization (PC & Android)**: Users can customize their Workspace Name and primary Accent Color (`Orange | Blue | Emerald | Slate`), plus speed (`0.5x..2x`) & `-30s/-15s/+15s/+30s` transport controls.

## [1.1.0] - 2026-11-28
### Added
- **24/7 Background Archiver Engine (Rust)**: Added `desktop-rust/src/archiver.rs` with Start/Stop UI controls, device-aware concurrency semaphore, FFmpeg RTSP→MP4 `+faststart` segmenting, resumable Drive v3 upload, and automatic Telegram notification when Drive quota reaches `>= 80%`.
- **Full Android Public App Upgrade (`ImouCloudStudio-Public.apk`)**: Added `DriveStreamProxy.java` (10-min CDN redirect cache + 4 MiB async read-ahead), inline `VideoView` Drive playback, `>= 80%` Drive cleanup advisor, 1-click Smart LAN ONVIF camera discovery, and hardware CPU profile readout.
- **Automated Dual Release CI**: Added `.github/workflows/release.yml` to automatically build and publish BOTH `ImouCloudStudio-PC-Windows-x64.exe` and `ImouCloudStudio-Public.apk` on every `v*` tag.
- **Expanded Setup Guide**: Step-by-step instructions for creating a free Google Cloud OAuth Client ID (EN/VI).

## [1.0.0] - 2026-11-28
### Added
- **PC Edition (Rust + Tauri v2)**: Lightweight native desktop app (~10 MB binary, low RAM) with bilingual **EN / VI** Setup Wizard and Dashboard.
- **Android Public Edition (`ImouCloudStudio-Public.apk`)**: Standalone public APK signed by `pachipdz` with zero embedded personal secrets, first-run Setup Wizard, OpenAPI camera discovery, Google Drive OAuth verification, PC Host pairing, and Telegram Bot test.
- **Unlimited Cameras**: Paginated `deviceBaseList` discovery (`bindId` pagination) + unlimited RTSP / LAN camera additions.
- **Smart LAN Camera Discovery**: One-click ONVIF WS-Discovery (`239.255.255.250:3702`) identifying Imou / Dahua / ONVIF cameras on the local network.
- **Smart Google Drive Storage Monitor & Cleanup Advisor**: Automatically flags when Drive quota reaches `>= 80%`, letting users delete by specific date or older-than-N-days permanently.
- **Device-Aware Download Concurrency**: Automatically detects hardware CPU threads and recommends optimal per-camera & total concurrency, with full custom override.
- **Fast Google Drive Media Proxy**: Embedded Axum server with 10-minute CDN redirect URL caching + 4 MiB async read-ahead channel.
- **CI/CD & Secret-Leak Guard**: GitHub Actions workflow validating Rust tests and blocking accidental personal secret commits.
