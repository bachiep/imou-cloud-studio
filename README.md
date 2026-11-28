# Imou Cloud Studio (International Edition)

Open-source, privacy-first **PC (Rust + Tauri v2)** and **Android** suite for viewing, managing, and archiving Imou cameras to your own **Google Drive** with optional **Telegram** alerts.

> **Zero hardcoded credentials.** Every user signs in with their own Imou account / OpenAPI / RTSP cameras, their own Google Drive, and their own Telegram Bot through a guided bilingual (**English / Tiếng Việt**) Setup Wizard.

---

## Folder Structure

```text
imou-cloud-studio/
├── desktop-rust/        # PC Edition — Rust + Tauri v2 (~10 MB binary, ~40 MB RAM)
│   ├── src/             # Native Rust backend (Imou auth, Drive OAuth2, CDN proxy, Telegram)
│   └── ui/              # Bilingual EN / VI Setup Wizard & Dashboard
├── mobile-android/      # Android Edition — Standalone Public APK (zero embedded secrets)
│   ├── src/             # First-run Setup Wizard, Live/Playback, Drive CDN Read-Ahead Proxy
│   └── scripts/         # Reproducible public APK build script
└── docs/                # Architecture & user setup guides
```

## Key Features

- **Bilingual UI (English & Tiếng Việt)** — Auto-detects system language with instant toggle.
- **Flexible Imou Onboarding** — Sign in via Imou Account, official Imou Open Platform (`AppId` / `AppSecret`), or add local RTSP cameras manually.
- **Fast Google Drive Archiving & Playback** — OAuth2 browser sign-in (or 1-click `rclone.conf` import), 10-minute CDN redirect caching, and 4 MiB async read-ahead buffering for smooth video scrubbing.
- **Optional Telegram Bot Alerts** — Built-in test button with support for supergroup Topic IDs.
- **PC + Mobile Pairing** — Run the ultra-lightweight Rust desktop app on Windows/macOS/Linux and pair the Android app over LAN with token authentication, or run Android standalone.

## Quick Start

### PC Edition (Rust + Tauri v2)
```bash
cd desktop-rust
cargo test
cargo build --release
```

### Android Edition (Public APK)
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File mobile-android\scripts\build-apk.ps1
```

## License

MIT License — see [LICENSE](LICENSE).
