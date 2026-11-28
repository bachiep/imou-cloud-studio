# Graph Report - imou-cloud-studio  (2026-11-28)

## Corpus Check
- Corpus is ~11,439 words - fits in a single context window. You may not need a graph.

## Summary
- 266 nodes · 503 edges · 16 communities (9 shown, 7 thin omitted)
- Extraction: 92% EXTRACTED · 8% INFERRED · 0% AMBIGUOUS · INFERRED: 41 edges (avg confidence: 0.85)
- Token cost: 0 input · 0 output

## Community Hubs (Navigation)
- Module: MainActivity
- Module: config
- Module: config
- Module: CloudApiClient
- Module: ci
- Module: imou
- Module: config
- Module: tauri.conf
- Module: app
- Module: default
- Module: CHANGELOG
- Module: Cargo

## God Nodes (most connected - your core abstractions)
1. `SetupStore` - 26 edges
2. `AppSettings` - 16 edges
3. `AppState` - 16 edges
4. `MainActivity` - 13 edges
5. `save_settings()` - 12 edges
6. `api_drive_stream()` - 11 edges
7. `CloudApiClient` - 9 edges
8. `DriveConfig` - 8 edges
9. `ProxyState` - 8 edges
10. `CameraEntry` - 7 edges

## Surprising Connections (you probably didn't know these)
- `api_drive_stream()` --calls--> `refresh_access_token()`  [INFERRED]
  desktop-rust/src/media_proxy.rs → desktop-rust/src/drive.rs
- `cmd_imou_openapi_connect()` --calls--> `connect_openapi()`  [INFERRED]
  desktop-rust/src/lib.rs → desktop-rust/src/imou.rs
- `Architecture & SDLC Lifecycle` --enforces--> `Local-First Security Policy`  [EXTRACTED]
  docs/ARCHITECTURE.md → SECURITY.md
- `Release Changelog v1.0.0` --documents--> `Architecture & SDLC Lifecycle`  [EXTRACTED]
  CHANGELOG.md → docs/ARCHITECTURE.md
- `cmd_get_device_profile()` --calls--> `recommended_concurrency_for_device()`  [INFERRED]
  desktop-rust/src/lib.rs → desktop-rust/src/config.rs

## Import Cycles
- None detected.

## Communities (16 total, 7 thin omitted)

### Community 1 - "Module: config"
Cohesion: 0.13
Nodes (34): CameraEntry, DriveConfig, save_settings(), cleanup_drive_files(), DriveCleanupResult, DriveFileItem, DriveOAuthOutcome, DriveQuotaInfo (+26 more)

### Community 2 - "Module: config"
Cohesion: 0.11
Nodes (11): AppSettings, api_cameras(), api_drive_stream(), api_health(), CachedCdnUrl, is_authorized(), ProxyState, spawn_local_media_server() (+3 more)

### Community 4 - "Module: ci"
Cohesion: 0.10
Nodes (22): name, runs-on, steps, jobs, android-public, rust-pc, name, on (+14 more)

### Community 5 - "Module: imou"
Cohesion: 0.16
Nodes (10): build_openapi_body(), compute_openapi_sign(), connect_openapi(), discover_lan_cameras(), DiscoveredLanCamera, extract_onvif_scope_value(), openapi_base_url(), openapi_sign_matches_imou_md5_spec() (+2 more)

### Community 6 - "Module: config"
Cohesion: 0.14
Nodes (10): config_file_path(), default_settings_contain_zero_personal_credentials(), DeviceHardwareRecommendation, DownloadProfile, ImouConfig, load_settings(), recommended_concurrency_for_device(), TelegramConfig (+2 more)

### Community 7 - "Module: tauri.conf"
Cohesion: 0.12
Nodes (15): app, security, windows, withGlobalTauri, build, frontendDist, bundle, active (+7 more)

### Community 8 - "Module: app"
Cohesion: 0.44
Nodes (7): applyI18n(), escapeHtml(), init(), loadVault(), renderCameras(), switchTab(), t()

### Community 9 - "Module: default"
Cohesion: 0.33
Nodes (5): description, identifier, permissions, $schema, windows

### Community 10 - "Module: CHANGELOG"
Cohesion: 0.50
Nodes (4): Architecture & SDLC Lifecycle, Release Changelog v1.0.0, Local-First Security Policy, User Setup Guide (EN/VI)

## Knowledge Gaps
- **4 isolated node(s):** `imou-cloud-studio`, `User Setup Guide (EN/VI)`, `Local-First Security Policy`, `Release Changelog v1.0.0`
  These have ≤1 connection - possible missing edges or undocumented components. (Counts symbols only; 83 node(s) total have ≤1 connection when file, concept and rationale nodes are included.)
- **7 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `AppSettings` connect `Module: config` to `Module: config`, `Module: config`?**
  _High betweenness centrality (0.062) - this node is a cross-community bridge._
- **What connects `imou-cloud-studio`, `User Setup Guide (EN/VI)`, `Local-First Security Policy` to the rest of the system?**
  _4 weakly-connected nodes found - possible documentation gaps or missing edges._
- **Should `Module: MainActivity` be split into smaller, more focused modules?**
  _Cohesion score 0.05868118572292801 - nodes in this community are weakly interconnected._
- **Should `Module: config` be split into smaller, more focused modules?**
  _Cohesion score 0.12896405919661733 - nodes in this community are weakly interconnected._
- **Should `Module: config` be split into smaller, more focused modules?**
  _Cohesion score 0.1051693404634581 - nodes in this community are weakly interconnected._
- **Should `Module: CloudApiClient` be split into smaller, more focused modules?**
  _Cohesion score 0.13405797101449277 - nodes in this community are weakly interconnected._
- **Should `Module: ci` be split into smaller, more focused modules?**
  _Cohesion score 0.09881422924901186 - nodes in this community are weakly interconnected._