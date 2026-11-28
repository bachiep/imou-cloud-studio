# Imou Cloud Studio — Setup Guide (EN / VI)

> Signed by **pachipdz** · MIT License · Local-first privacy (0% credentials leave your devices)

## 1. Connecting Imou Cameras
1. **Imou Account (Email/Phone + Password)**: Choose your region (`Asia-Pacific / sg`, `Americas / or`, `Europe / fk`) and sign in.
2. **Imou Open Platform (Recommended for 24/7)**: Create a free developer AppId & AppSecret at `https://open.imoulife.com`, enter them in **OpenAPI**, and click **Connect & Discover Cameras**.
3. **Manual RTSP**: Add local LAN cameras directly via `rtsp://admin:<SafetyCode>@<CameraIP>:554/cam/realmonitor?channel=1&subtype=0`.

## 2. Connecting Google Drive
- Create a free **Desktop App OAuth Client ID & Secret** in Google Cloud Console (enable **Google Drive API**), then click **Sign In with Google (Browser)** in the PC app — or paste your existing `rclone.conf` token snippet.
- Using your own free OAuth Client ID guarantees zero shared quota limits (`403 RATE_LIMIT_EXCEEDED`).

## 3. Optional Telegram Bot Alerts
- Create a bot via `@BotFather`, paste your `Bot Token` + `Chat ID` (and optional `Topic ID` for supergroup forums), and click **Save & Send Test Message**.

## 4. Pairing Android Phone with PC Host
- In the PC app, open **Mobile Pair**, enable **Allow LAN connections (0.0.0.0)**, and enter the PC's LAN IP + Port + `X-Imou-Token` inside the Android app — or run the Android app standalone.
