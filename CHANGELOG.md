# Changelog

All notable changes to **Imou Cloud Studio** (maintained by **pachipdz**, MIT License) are documented in this file.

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
