# Imou Cloud Studio — Setup Guide (EN / VI)

> Signed by **pachipdz** · MIT License · Local-first privacy (0% credentials leave your devices)

## 1. Connecting Imou Cameras (Unlimited Cameras)
1. **Imou Account (Email/Phone + Password)**: Select your region (`Asia-Pacific / sg`, `Americas / or`, `Europe / fk`) and sign in.
2. **Imou Open Platform (Recommended for 24/7)**:
   - Visit `https://open.imoulife.com`, register a free developer account, create an App to get `AppId` + `AppSecret`.
   - Enter them in the **OpenAPI** tab → click **Connect & Discover Cameras** (paginated automatically for unlimited cameras).
3. **Smart LAN Scan & Manual RTSP**:
   - Click **Smart Scan LAN Cameras** to auto-discover Imou/Dahua/ONVIF cameras on your Wi-Fi/LAN, or enter `rtsp://admin:<SafetyCode>@<CameraIP>:554/cam/realmonitor?channel=1&subtype=0`.

## 2. Creating Your Own Free Google OAuth Client ID (Zero Rate Limits)
1. Go to [Google Cloud Console](https://console.cloud.google.com/) and create a new project (e.g., `ImouCloudStudio`).
2. Open **APIs & Services → Library**, search for **Google Drive API**, and click **Enable**.
3. Open **APIs & Services → OAuth consent screen**, select **External**, fill in App Name, and add your own Gmail under **Test users**.
4. Open **APIs & Services → Credentials → Create Credentials → OAuth client ID → Desktop app**.
5. Copy the **Client ID** and **Client Secret** into **Imou Cloud Studio**, then click **Sign In with Google (Browser)** (or paste an existing `rclone.conf` token).

## 3. Smart Storage Cleanup Advisor (>= 80% Full)
- When your Google Drive reaches **≥ 80% capacity**, Imou Cloud Studio displays a warning banner in **Drive Vault** (and optionally notifies your Telegram Bot).
- Choose a specific date (`YYYY-MM-DD`) or enter `older than N days` to permanently reclaim storage immediately.

## 4. Device-Aware Download Threads
- Imou Cloud Studio automatically inspects your device's CPU threads and recommends balanced `streams/camera` and `max_total_streams` values. You can switch to **Custom** anytime.

## 5. Optional Telegram Bot Alerts
- Create a bot via `@BotFather`, enter `Bot Token` + `Chat ID` (and optional `Topic ID`), and click **Save & Send Test Message**.
