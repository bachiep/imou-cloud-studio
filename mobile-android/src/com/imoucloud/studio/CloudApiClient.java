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
                    if (c == null) continue;
                    String name = c.optString("name", "Camera " + (i + 1));
                    String brand = c.optString("brand", "PC-Host");
                    String hlsPath = c.optString("liveHlsPath", "");
                    String liveUrl = !hlsPath.isEmpty()
                        ? (clean + hlsPath + (!token.isEmpty() ? ("?token=" + URLEncoder.encode(token, "UTF-8")) : ""))
                        : "";
                    JSONObject row = new JSONObject();
                    row.put("name", name);
                    row.put("brand", brand);
                    row.put("url", liveUrl);
                    cams.add(row.toString());
                }
            }
            return new SimpleResult(true, "Paired with PC Host (" + cams.size() + " camera(s) imported).", cams);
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

    public static final class DriveFileRow {
        public final String id;
        public final String name;
        public final long sizeBytes;
        public final String modifiedTime;
        public DriveFileRow(String id, String name, long sizeBytes, String modifiedTime) {
            this.id = id;
            this.name = name;
            this.sizeBytes = sizeBytes;
            this.modifiedTime = modifiedTime;
        }
    }

    public static final class DriveQuotaState {
        public final long limitBytes;
        public final long usageBytes;
        public final double usagePercent;
        public final boolean needsCleanup;
        public DriveQuotaState(long limitBytes, long usageBytes) {
            this.limitBytes = limitBytes;
            this.usageBytes = usageBytes;
            this.usagePercent = limitBytes > 0 ? Math.round((usageBytes * 1000.0) / limitBytes) / 10.0 : 0.0;
            this.needsCleanup = this.usagePercent >= 80.0;
        }
    }

    public static String fetchDriveAccessToken(String clientId, String clientSecret, String refreshToken) {
        try {
            if (clientId.isEmpty() || refreshToken.isEmpty()) return "";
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
            if (conn.getResponseCode() == 200) {
                JSONObject j = new JSONObject(readBody(conn));
                return j.optString("access_token", "");
            }
        } catch (Throwable ignored) {}
        return "";
    }

    public static DriveQuotaState fetchDriveQuota(String accessToken) {
        try {
            if (accessToken.isEmpty()) return new DriveQuotaState(0, 0);
            HttpURLConnection conn = (HttpURLConnection) new URL("https://www.googleapis.com/drive/v3/about?fields=storageQuota(limit,usage)").openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("Authorization", "Bearer " + accessToken);
            if (conn.getResponseCode() == 200) {
                JSONObject sq = new JSONObject(readBody(conn)).optJSONObject("storageQuota");
                if (sq != null) {
                    return new DriveQuotaState(
                        Long.parseLong(sq.optString("limit", "0")),
                        Long.parseLong(sq.optString("usage", "0"))
                    );
                }
            }
        } catch (Throwable ignored) {}
        return new DriveQuotaState(0, 0);
    }

    public static List<DriveFileRow> listDriveMp4s(String accessToken) {
        return listDriveMp4s(accessToken, 2);
    }

    public static List<DriveFileRow> listDriveMp4s(String accessToken, int maxPages) {
        List<DriveFileRow> out = new ArrayList<>();
        try {
            if (accessToken.isEmpty()) return out;
            String q = URLEncoder.encode("mimeType='video/mp4' and trashed=false", "UTF-8");
            String pageToken = "";
            for (int page = 0; page < Math.max(1, maxPages); page++) {
                String url = "https://www.googleapis.com/drive/v3/files?q=" + q
                    + "&orderBy=modifiedTime%20desc&pageSize=100&fields=nextPageToken,files(id,name,size,modifiedTime)&supportsAllDrives=true&includeItemsFromAllDrives=true"
                    + (!pageToken.isEmpty() ? ("&pageToken=" + URLEncoder.encode(pageToken, "UTF-8")) : "");
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(10_000);
                conn.setRequestProperty("Authorization", "Bearer " + accessToken);
                if (conn.getResponseCode() != 200) {
                    conn.disconnect();
                    break;
                }
                JSONObject root = new JSONObject(readBody(conn));
                conn.disconnect();
                JSONArray arr = root.optJSONArray("files");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject f = arr.optJSONObject(i);
                        if (f == null) continue;
                        out.add(new DriveFileRow(
                            f.optString("id", ""),
                            f.optString("name", ""),
                            Long.parseLong(f.optString("size", "0")),
                            f.optString("modifiedTime", "")
                        ));
                    }
                }
                pageToken = root.optString("nextPageToken", "");
                if (pageToken.isEmpty()) break;
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static String[] parseRcloneConf(String raw) {
        String cid = "";
        String csec = "";
        String rt = "";
        if (raw != null) {
            for (String line : raw.split("\\r?\\n")) {
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String k = line.substring(0, eq).trim().toLowerCase(Locale.US);
                String v = line.substring(eq + 1).trim();
                if ("client_id".equals(k)) cid = v;
                else if ("client_secret".equals(k)) csec = v;
                else if ("token".equals(k) && v.startsWith("{")) {
                    try {
                        rt = new JSONObject(v).optString("refresh_token", "");
                    } catch (Throwable ignored) {}
                }
            }
        }
        return new String[]{cid, csec, rt};
    }

    public static SimpleResult cleanupDriveByDate(String accessToken, String ymdFilter) {
        try {
            if (accessToken.isEmpty() || ymdFilter.trim().isEmpty()) {
                return new SimpleResult(false, "Enter date YYYY-MM-DD to clean up.", new ArrayList<>());
            }
            List<DriveFileRow> files = listDriveMp4s(accessToken, 15);
            int deleted = 0;
            long freed = 0;
            for (DriveFileRow f : files) {
                if (f.modifiedTime.startsWith(ymdFilter.trim()) || f.name.contains(ymdFilter.trim())) {
                    HttpURLConnection conn = (HttpURLConnection) new URL("https://www.googleapis.com/drive/v3/files/" + f.id + "?supportsAllDrives=true").openConnection();
                    conn.setRequestMethod("DELETE");
                    conn.setConnectTimeout(6000);
                    conn.setReadTimeout(10_000);
                    conn.setRequestProperty("Authorization", "Bearer " + accessToken);
                    int code = conn.getResponseCode();
                    if (code < 300 || code == 404) {
                        deleted++;
                        freed += f.sizeBytes;
                    }
                    conn.disconnect();
                }
            }
            return new SimpleResult(true, String.format(Locale.US, "Deleted %d file(s), freed %.1f MB.", deleted, freed / (1024.0 * 1024.0)), new ArrayList<>());
        } catch (Throwable t) {
            return new SimpleResult(false, "Cleanup error: " + t.getMessage(), new ArrayList<>());
        }
    }

    public static List<String> discoverLanCamerasOnvif() {
        List<String> found = new ArrayList<>();
        try (java.net.DatagramSocket sock = new java.net.DatagramSocket()) {
            sock.setBroadcast(true);
            sock.setSoTimeout(1500);
            String probe = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><e:Envelope xmlns:e=\"http://www.w3.org/2003/05/soap-envelope\" xmlns:w=\"http://schemas.xmlsoap.org/ws/2004/08/addressing\" xmlns:d=\"http://schemas.xmlsoap.org/ws/2005/04/discovery\" xmlns:dn=\"http://www.onvif.org/ver10/network/wsdl\"><e:Header><w:MessageID>uuid:" + UUID.randomUUID() + "</w:MessageID><w:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To><w:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action></e:Header><e:Body><d:Probe><d:Types>dn:NetworkVideoTransmitter</d:Types></d:Probe></e:Body></e:Envelope>";
            byte[] data = probe.getBytes(StandardCharsets.UTF_8);
            sock.send(new java.net.DatagramPacket(data, data.length, java.net.InetAddress.getByName("239.255.255.250"), 3702));
            long end = System.currentTimeMillis() + 1600L;
            byte[] buf = new byte[4096];
            while (System.currentTimeMillis() < end) {
                try {
                    java.net.DatagramPacket pkt = new java.net.DatagramPacket(buf, buf.length);
                    sock.receive(pkt);
                    String ip = pkt.getAddress().getHostAddress();
                    String entry = ip + " (ONVIF/Imou)";
                    if (!found.contains(entry)) found.add(entry);
                } catch (java.net.SocketTimeoutException ste) {
                    break;
                }
            }
        } catch (Throwable ignored) {}
        return found;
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
