package com.imoucloud.studio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Pure-Java client for Imou OpenAPI, Google Drive v3, Telegram Bot API, and PC Host pairing.
 * Zero hardcoded user credentials — everything is supplied by the end user in the Setup Wizard.
 */
public final class CloudApiClient {
    public static final class SimpleResult {
        public final boolean ok;
        public final String message;
        public final List<String> items;

        public SimpleResult(boolean ok, String message, List<String> items) {
            this.ok = ok;
            this.message = message;
            this.items = items;
        }
    }

    public static SimpleResult connectImouOpenApi(String region, String appId, String appSecret) {
        try {
            if (appId.isEmpty() || appSecret.isEmpty()) {
                return new SimpleResult(false, "AppId and AppSecret are required.", new ArrayList<>());
            }
            String base = "https://openapi-sg.easy4ip.com/openapi";
            if ("or".equalsIgnoreCase(region) || "us".equalsIgnoreCase(region)) {
                base = "https://openapi-or.easy4ip.com/openapi";
            } else if ("fk".equalsIgnoreCase(region) || "eu".equalsIgnoreCase(region)) {
                base = "https://openapi-fk.easy4ip.com/openapi";
            }

            long timeSec = System.currentTimeMillis() / 1000L;
            String nonce = UUID.randomUUID().toString().replace("-", "");
            String sign = md5Hex("time:" + timeSec + ",nonce:" + nonce + ",appSecret:" + appSecret);
            JSONObject req = new JSONObject();
            req.put("id", nonce);
            JSONObject sys = new JSONObject();
            sys.put("ver", "1.0");
            sys.put("appId", appId);
            sys.put("sign", sign);
            sys.put("time", timeSec);
            sys.put("nonce", nonce);
            req.put("system", sys);
            req.put("params", new JSONObject());

            String resp = postJson(base + "/accessToken", req.toString(), null);
            JSONObject parsed = new JSONObject(resp);
            JSONObject result = parsed.optJSONObject("result");
            if (result == null || !"0".equals(result.optString("code"))) {
                String msg = result != null ? result.optString("msg", "Auth rejected") : "Invalid response";
                return new SimpleResult(false, "Imou OpenAPI error: " + msg, new ArrayList<>());
            }
            String token = result.optJSONObject("data") != null
                ? result.optJSONObject("data").optString("accessToken", "")
                : "";
            List<String> cams = new ArrayList<>();
            if (!token.isEmpty()) {
                long t2 = System.currentTimeMillis() / 1000L;
                String n2 = UUID.randomUUID().toString().replace("-", "");
                String s2 = md5Hex("time:" + t2 + ",nonce:" + n2 + ",appSecret:" + appSecret);
                JSONObject lReq = new JSONObject();
                lReq.put("id", n2);
                JSONObject lSys = new JSONObject();
                lSys.put("ver", "1.0");
                lSys.put("appId", appId);
                lSys.put("sign", s2);
                lSys.put("time", t2);
                lSys.put("nonce", n2);
                lReq.put("system", lSys);
                JSONObject lParams = new JSONObject();
                lParams.put("token", token);
                lParams.put("bindId", -1);
                lParams.put("limit", 32);
                lParams.put("type", "bindAndShare");
                lReq.put("params", lParams);
                String lResp = postJson(base + "/deviceBaseList", lReq.toString(), null);
                JSONObject lp = new JSONObject(lResp);
                JSONObject lr = lp.optJSONObject("result");
                JSONObject ld = lr != null ? lr.optJSONObject("data") : null;
                JSONArray arr = ld != null ? ld.optJSONArray("deviceList") : null;
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject d = arr.optJSONObject(i);
                        if (d != null) {
                            cams.add(d.optString("name", d.optString("deviceId", "Camera"))
                                + " (" + d.optString("deviceId", "") + ")");
                        }
                    }
                }
            }
            return new SimpleResult(true, "Connected! Discovered " + cams.size() + " camera(s).", cams);
        } catch (Throwable t) {
            return new SimpleResult(false, "Error: " + t.getMessage(), new ArrayList<>());
        }
    }

    public static SimpleResult testPcHostConnection(String baseUrl, String token) {
        try {
            String clean = baseUrl.trim().replaceAll("/+$", "");
            if (clean.isEmpty()) return new SimpleResult(false, "PC Host URL is required.", new ArrayList<>());
            HttpURLConnection conn = (HttpURLConnection) new URL(clean + "/api/cameras").openConnection();
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(6000);
            if (!token.isEmpty()) conn.setRequestProperty("X-Imou-Token", token);
            int code = conn.getResponseCode();
            if (code != 200) {
                return new SimpleResult(false, "PC Host returned HTTP " + code, new ArrayList<>());
            }
            String body = readBody(conn);
            JSONObject j = new JSONObject(body);
            JSONArray arr = j.optJSONArray("cameras");
            List<String> cams = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject c = arr.optJSONObject(i);
                    if (c != null) cams.add(c.optString("name", "Camera"));
                }
            }
            return new SimpleResult(true, "Paired with PC Host (" + cams.size() + " camera(s)).", cams);
        } catch (Throwable t) {
            return new SimpleResult(false, "PC Host unreachable: " + t.getMessage(), new ArrayList<>());
        }
    }

    public static SimpleResult testTelegramBot(String botToken, String chatId, String topicId, boolean vi) {
        try {
            if (botToken.isEmpty() || chatId.isEmpty()) {
                return new SimpleResult(false, "Bot Token and Chat ID are required.", new ArrayList<>());
            }
            JSONObject payload = new JSONObject();
            payload.put("chat_id", chatId.trim());
            payload.put("text", vi
                ? "Imou Cloud Studio (Android) đã kết nối Telegram thành công! (by pachipdz)"
                : "Imou Cloud Studio (Android) connected to Telegram successfully! (by pachipdz)");
            if (!topicId.trim().isEmpty()) {
                try {
                    long tid = Long.parseLong(topicId.trim());
                    if (tid > 0) payload.put("message_thread_id", tid);
                } catch (NumberFormatException ignored) {}
            }
            String resp = postJson("https://api.telegram.org/bot" + botToken.trim() + "/sendMessage", payload.toString(), null);
            JSONObject j = new JSONObject(resp);
            boolean ok = j.optBoolean("ok", false);
            return new SimpleResult(ok, ok ? "Telegram test sent!" : j.optString("description", "Failed"), new ArrayList<>());
        } catch (Throwable t) {
            return new SimpleResult(false, "Telegram error: " + t.getMessage(), new ArrayList<>());
        }
    }

    public static SimpleResult testDriveRefreshToken(String clientId, String clientSecret, String refreshToken) {
        try {
            if (clientId.isEmpty() || refreshToken.isEmpty()) {
                return new SimpleResult(false, "Client ID and Refresh Token are required.", new ArrayList<>());
            }
            String form = "grant_type=refresh_token"
                + "&client_id=" + URLEncoder.encode(clientId.trim(), "UTF-8")
                + "&client_secret=" + URLEncoder.encode(clientSecret.trim(), "UTF-8")
                + "&refresh_token=" + URLEncoder.encode(refreshToken.trim(), "UTF-8");
            HttpURLConnection conn = (HttpURLConnection) new URL("https://oauth2.googleapis.com/token").openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(form.getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            if (code == 200) {
                return new SimpleResult(true, "Google Drive OAuth token verified!", new ArrayList<>());
            }
            return new SimpleResult(false, "Google OAuth returned HTTP " + code, new ArrayList<>());
        } catch (Throwable t) {
            return new SimpleResult(false, "Drive error: " + t.getMessage(), new ArrayList<>());
        }
    }

    private static String postJson(String urlStr, String json, String token) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(10000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        if (token != null && !token.isEmpty()) conn.setRequestProperty("X-Imou-Token", token);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(json.getBytes(StandardCharsets.UTF_8));
        }
        return readBody(conn);
    }

    private static String readBody(HttpURLConnection conn) throws Exception {
        java.io.InputStream is = conn.getResponseCode() < 400 ? conn.getInputStream() : conn.getErrorStream();
        if (is == null) return "{}";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private static String md5Hex(String input) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(32);
        for (byte b : digest) sb.append(String.format(Locale.US, "%02x", b & 0xff));
        return sb.toString();
    }
}
