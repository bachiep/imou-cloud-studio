# Changelog

All notable changes to **Imou Cloud Studio** (maintained by **pachipdz**, MIT License) are documented in this file.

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
