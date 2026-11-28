package com.imoucloud.studio;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Local-only user configuration store for Imou Cloud Studio (Public Edition).
 * Contains ZERO hardcoded personal keys, camera serials, or cloud tokens.
 * Signed by pachipdz (MIT License).
 */
public final class SetupStore {
    private static final String PREFS = "imou_cloud_studio_public_prefs";

    public final SharedPreferences prefs;

    public SetupStore(Context ctx) {
        this.prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public String getWorkspaceName() { return prefs.getString("workspace_name", "Imou Cloud Studio"); }
    public void setWorkspaceName(String v) { prefs.edit().putString("workspace_name", v).apply(); }
    public String getAccentHex() { return prefs.getString("accent_hex", "#EA580C"); }
    public void setAccentHex(String v) { prefs.edit().putString("accent_hex", v).apply(); }
    public String getSavedCamerasJson() { return prefs.getString("saved_cameras_json", "[]"); }
    public void setSavedCamerasJson(String v) { prefs.edit().putString("saved_cameras_json", v).apply(); }

    public String getLang() { return prefs.getString("lang", "auto"); }
    public void setLang(String v) { prefs.edit().putString("lang", v).apply(); }

    public String getImouMode() { return prefs.getString("imou_mode", "account"); }
    public String getImouRegion() { return prefs.getString("imou_region", "sg"); }
    public String getImouAccount() { return prefs.getString("imou_account", ""); }
    public String getImouAppId() { return prefs.getString("imou_app_id", ""); }
    public String getImouAppSecret() { return prefs.getString("imou_app_secret", ""); }
    public String getPcHostUrl() { return prefs.getString("pc_host_url", ""); }
    public String getPcHostToken() { return prefs.getString("pc_host_token", ""); }

    public String getDriveClientId() { return prefs.getString("drive_client_id", ""); }
    public String getDriveClientSecret() { return prefs.getString("drive_client_secret", ""); }
    public String getDriveRefreshToken() { return prefs.getString("drive_refresh_token", ""); }
    public String getDriveFolderName() { return prefs.getString("drive_folder", "ImouCloudStudio"); }

    public String getTgBotToken() { return prefs.getString("tg_bot_token", ""); }
    public String getTgChatId() { return prefs.getString("tg_chat_id", ""); }
    public String getTgTopicId() { return prefs.getString("tg_topic_id", ""); }

    public boolean isSetupCompleted() { return prefs.getBoolean("setup_completed", false); }

    public void saveImou(String mode, String region, String account, String appId, String appSecret) {
        prefs.edit()
            .putString("imou_mode", mode)
            .putString("imou_region", region)
            .putString("imou_account", account)
            .putString("imou_app_id", appId)
            .putString("imou_app_secret", appSecret)
            .apply();
    }

    public void savePcHost(String url, String token) {
        prefs.edit()
            .putString("pc_host_url", url)
            .putString("pc_host_token", token)
            .apply();
    }

    public void saveDrive(String clientId, String clientSecret, String refreshToken, String folder) {
        prefs.edit()
            .putString("drive_client_id", clientId)
            .putString("drive_client_secret", clientSecret)
            .putString("drive_refresh_token", refreshToken)
            .putString("drive_folder", folder)
            .apply();
    }

    public void saveTelegram(String botToken, String chatId, String topicId) {
        prefs.edit()
            .putString("tg_bot_token", botToken)
            .putString("tg_chat_id", chatId)
            .putString("tg_topic_id", topicId)
            .apply();
    }

    public void markSetupCompleted(boolean done) {
        prefs.edit().putBoolean("setup_completed", done).apply();
    }
}
