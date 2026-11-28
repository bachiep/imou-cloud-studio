package com.imoucloud.studio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Modular Unified API v1 client for pairing Android with the PC Rust Host (v2.0.0).
 * Supports 1-tap JSON pair payloads, per-camera 24h Catalog Timeline, VOD streaming,
 * and live Queue/Watchdog system status.
 */
public final class HostV1Client {
    public static final class PairPayload {
        public final String url;
        public final String token;
        public final String workspace;
        public PairPayload(String url, String token, String workspace) {
            this.url = url;
            this.token = token;
            this.workspace = workspace;
        }
    }

    public static final class VodSegment {
        public final String segmentId;
        public final String camName;
        public final long startTs;
        public final long sizeBytes;
        public final String status;
        public final String streamUrl;
        public VodSegment(String segmentId, String camName, long startTs, long sizeBytes, String status, String streamUrl) {
            this.segmentId = segmentId;
            this.camName = camName;
            this.startTs = startTs;
            this.sizeBytes = sizeBytes;
            this.status = status;
            this.streamUrl = streamUrl;
        }
    }

    public static final class TimelineDay {
        public final boolean ok;
        public final String message;
        public final boolean[] slots30m;
        public final List<VodSegment> segments;
        public TimelineDay(boolean ok, String message, boolean[] slots30m, List<VodSegment> segments) {
            this.ok = ok;
            this.message = message;
            this.slots30m = slots30m;
            this.segments = segments;
        }
    }

    public static PairPayload parsePairPayload(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (!s.startsWith("{")) return null;
        try {
            JSONObject j = new JSONObject(s);
            String u = j.optString("url", "").trim();
            String t = j.optString("token", "").trim();
            String w = j.optString("workspace", "").trim();
            if (!u.isEmpty() && !t.isEmpty()) return new PairPayload(u, t, w);
        } catch (Throwable ignored) {}
        return null;
    }

    public static String fetchSystemStatusLine(String hostUrl, String token) {
        try {
            if (hostUrl == null || hostUrl.trim().isEmpty()) return "";
            String base = hostUrl.trim().replaceAll("/+$", "");
            String resp = getJson(base + "/api/v1/system/status", token);
            JSONObject root = new JSONObject(resp);
            if (!root.optBoolean("ok", false)) return "";
            JSONObject q = root.optJSONObject("uploadQueue");
            JSONObject arch = root.optJSONObject("archiver");
            int pend = q != null ? q.optInt("pending_count", 0) : 0;
            long synced = q != null ? q.optLong("uploaded_total", 0) : 0;
            int segs = root.optInt("catalogSegments", 0);
            boolean rec = arch != null && arch.optBoolean("running", false);
            return "PC Host: " + (rec ? "REC ON" : "Idle") + " · Queue: " + pend + " · Synced: " + synced + " · Catalog: " + segs;
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static TimelineDay fetchTimeline(String hostUrl, String token, String camId, String dateYmd) {
        boolean[] slots = new boolean[48];
        List<VodSegment> segs = new ArrayList<>();
        try {
            if (hostUrl == null || hostUrl.trim().isEmpty()) {
                return new TimelineDay(false, "PC Host not configured", slots, segs);
            }
            String base = hostUrl.trim().replaceAll("/+$", "");
            String url = base + "/api/v1/timeline?cam_id=" + URLEncoder.encode(camId == null ? "all" : camId, "UTF-8")
                + "&date=" + URLEncoder.encode(dateYmd == null ? "" : dateYmd, "UTF-8")
                + "&sync=true";
            String resp = getJson(url, token);
            JSONObject root = new JSONObject(resp);
            JSONObject tl = root.optJSONObject("timeline");
            if (tl == null) return new TimelineDay(false, "Empty timeline", slots, segs);
            JSONArray sl = tl.optJSONArray("slots_30m");
            if (sl != null) {
                for (int i = 0; i < Math.min(48, sl.length()); i++) slots[i] = sl.optBoolean(i, false);
            }
            JSONArray arr = tl.optJSONArray("segments");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String sid = o.optString("segment_id", "");
                    String vodUrl = base + "/api/v1/stream/vod/" + URLEncoder.encode(sid, "UTF-8")
                        + "?token=" + URLEncoder.encode(token == null ? "" : token, "UTF-8");
                    segs.add(new VodSegment(
                        sid,
                        o.optString("cam_name", "Camera"),
                        o.optLong("start_ts", 0),
                        o.optLong("size_bytes", 0),
                        o.optString("status", "drive_only"),
                        vodUrl
                    ));
                }
            }
            return new TimelineDay(true, "Loaded " + segs.size() + " segment(s) from PC Host", slots, segs);
        } catch (Throwable t) {
            return new TimelineDay(false, "PC Timeline error: " + t.getMessage(), slots, segs);
        }
    }

    private static String getJson(String urlStr, String token) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(8000);
        if (token != null && !token.trim().isEmpty()) {
            conn.setRequestProperty("X-Imou-Token", token.trim());
        }
        int code = conn.getResponseCode();
        InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (is == null) return "{}";
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }
}
