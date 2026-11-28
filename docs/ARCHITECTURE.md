# Architecture & Engineering Lifecycle — Imou Cloud Studio

> **Author / Maintainer**: `pachipdz` · **License**: MIT · **Privacy**: 100% Local-First (Zero Telemetry, Zero Embedded Secrets)

## 1. System Architecture

```text
┌─────────────────────────────────────────────────────────────────────────┐
│                    Imou Cloud Studio (International)                    │
├───────────────────────────────────┬─────────────────────────────────────┤
│   PC Edition (Rust + Tauri v2)    │   Mobile Edition (Android Native)   │
│  • Setup Wizard (EN / VI)         │  • First-run Setup Wizard (EN / VI) │
│  • Unlimited Cameras (Paginated)  │  • Standalone OpenAPI / Drive / TG  │
│  • Smart ONVIF/Imou LAN Discovery │  • Or 1-tap LAN Pairing to PC Host  │
│  • Google Drive OAuth2 + >80%     │  • Local-only SharedPreferences     │
│    Smart Storage Cleanup Advisor  │  • Signed with pachipdz public cert │
│  • Local Axum Proxy (10m CDN      │                                     │
│    cache + 4 MiB async read-ahead)│                                     │
│  • Hardware-aware Thread Profile  │                                     │
└───────────────────────────────────┴─────────────────────────────────────┘
```

## 2. Core Engineering Principles
1. **Zero Hardcoded Defaults**: Every camera, region, Drive folder, retention policy, Telegram bot, and concurrency limit is derived from real hardware telemetry (`available_parallelism`) and real user setup.
2. **Unlimited Camera Scale**: OpenAPI `deviceBaseList` uses `bindId` pagination (no 3-cam or 64-cam ceiling), paired with configurable `streams_per_camera` and `max_total_streams`.
3. **Long-Term Storage Sustainability**: Automatic Drive quota check (`>= 80%`) surfaces an interactive cleanup advisor allowing date-specific deletion or age-based pruning (`older_than_days`) bypassing Trash so quota recovers immediately.
4. **Reproducible CI & Secret-Leak Gate**: GitHub Actions (`.github/workflows/ci.yml`) runs `cargo test` and enforces an automated secret-leak scan on every push.

## 3. Product Lifecycle Roadmap
- **v1.0.0 (Current)**: Clean isolated public repo, Rust + Tauri v2 PC app, Android Public APK, EN/VI i18n, Unlimited Cameras, Smart LAN ONVIF Discovery, Device-Aware Thread Profile, >80% Drive Cleanup Advisor, Telegram Test Bot, MIT License (`pachipdz`).
- **v1.1.0**: Background 24/7 Rust RTSP/DHAV continuous segment archiver with FFmpeg sidecar auto-detection & per-camera health watchdog.
- **v1.2.0**: Native Android RTSP/ExoPlayer live grid + Drive CDN read-ahead player + QR-code pairing from PC to Phone.
- **v1.3.0**: Cross-platform signed installers (Windows `.msi`/`.nsis`, macOS `.dmg`, Linux `.AppImage`/`.deb`) via GitHub Actions Release workflow.
