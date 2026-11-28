package com.imoucloud.studio;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lightweight localhost HTTP Range proxy for Android VideoView with:
 * - 10-minute Google CDN redirect URL caching (eliminates 302 round-trips on seeks)
 * - 4 MiB async producer-consumer read-ahead buffer (64 x 64 KiB blocks)
 * Zero embedded credentials — uses the user's own OAuth access token at runtime.
 */
public final class DriveStreamProxy {
    private static final long CDN_TTL_MS = 10L * 60_000L;

    private static final class CachedCdn {
        final String url;
        final long expiresAt;
        CachedCdn(String u, long exp) { this.url = u; this.expiresAt = exp; }
    }

    private final ConcurrentHashMap<String, CachedCdn> cdnCache = new ConcurrentHashMap<>();
    private final ExecutorService clientPool = Executors.newCachedThreadPool();
    private final ExecutorService readAheadPool = Executors.newCachedThreadPool();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ServerSocket serverSocket;
    private int port = -1;
    private volatile String accessToken = "";

    public void setAccessToken(String token) {
        this.accessToken = token != null ? token : "";
    }

    public int ensureStarted() {
        if (running.get() && port > 0) return port;
        try {
            serverSocket = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
            port = serverSocket.getLocalPort();
            running.set(true);
            Thread acceptThread = new Thread(() -> {
                while (running.get() && !serverSocket.isClosed()) {
                    try {
                        Socket s = serverSocket.accept();
                        clientPool.execute(() -> handleClient(s));
                    } catch (Throwable ignored) {
                        if (!running.get()) break;
                    }
                }
            }, "DriveProxyAccept");
            acceptThread.setDaemon(true);
            acceptThread.start();
            return port;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    public String buildStreamUrl(String fileId) {
        int p = ensureStarted();
        if (p <= 0) return "";
        try {
            return "http://127.0.0.1:" + p + "/stream?id=" + URLEncoder.encode(fileId, "UTF-8");
        } catch (Throwable ignored) {
            return "";
        }
    }

    public void shutdown() {
        running.set(false);
        cdnCache.clear();
        try { if (serverSocket != null) serverSocket.close(); } catch (Throwable ignored) {}
        clientPool.shutdownNow();
        readAheadPool.shutdownNow();
    }

    private void handleClient(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(15_000);
            BufferedInputStream in = new BufferedInputStream(sock.getInputStream(), 4096);
            OutputStream out = new BufferedOutputStream(sock.getOutputStream(), 65536);

            String reqLine = readLine(in);
            if (reqLine == null || reqLine.isEmpty()) return;
            String[] parts = reqLine.split("\\s+");
            if (parts.length < 2) return;
            String target = parts[1];
            String rangeHdr = "";
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                if (line.toLowerCase(Locale.US).startsWith("range:")) {
                    rangeHdr = line.substring(6).trim();
                }
            }
            String fileId = extractParam(target, "id");
            if (fileId.isEmpty()) return;

            HttpURLConnection conn = openUpstream(fileId, rangeHdr);
            if (conn == null) {
                out.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }

            int code = conn.getResponseCode();
            StringBuilder hdr = new StringBuilder();
            hdr.append(code == 206 ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
            hdr.append("Content-Type: video/mp4\r\nAccept-Ranges: bytes\r\n");
            String cl = conn.getHeaderField("Content-Length");
            if (cl != null) hdr.append("Content-Length: ").append(cl).append("\r\n");
            String cr = conn.getHeaderField("Content-Range");
            if (cr != null) hdr.append("Content-Range: ").append(cr).append("\r\n");
            hdr.append("Connection: close\r\n\r\n");
            out.write(hdr.toString().getBytes(StandardCharsets.US_ASCII));
            out.flush();

            if ("HEAD".equalsIgnoreCase(parts[0])) {
                conn.disconnect();
                return;
            }

            final ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(64);
            final byte[] eof = new byte[0];
            final AtomicBoolean closed = new AtomicBoolean(false);
            Future<?> prod = readAheadPool.submit(() -> {
                try (InputStream is = conn.getInputStream()) {
                    byte[] buf = new byte[65536];
                    int n;
                    while (!closed.get() && running.get() && (n = is.read(buf)) != -1) {
                        byte[] copy = new byte[n];
                        System.arraycopy(buf, 0, copy, 0, n);
                        while (!closed.get() && running.get()) {
                            if (queue.offer(copy, 500L, TimeUnit.MILLISECONDS)) break;
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    try { conn.disconnect(); } catch (Throwable ignored) {}
                    if (!closed.get()) {
                        try { queue.offer(eof, 1000L, TimeUnit.MILLISECONDS); } catch (Throwable ignored) {}
                    }
                }
            });

            try {
                while (running.get()) {
                    byte[] blk = queue.poll(20L, TimeUnit.SECONDS);
                    if (blk == null || blk == eof) break;
                    out.write(blk);
                    out.flush();
                }
            } finally {
                closed.set(true);
                queue.clear();
                try { conn.disconnect(); } catch (Throwable ignored) {}
                prod.cancel(true);
            }
        } catch (Throwable ignored) {
        }
    }

    private HttpURLConnection openUpstream(String fileId, String rangeHdr) {
        CachedCdn c = cdnCache.get(fileId);
        if (c != null && System.currentTimeMillis() < c.expiresAt) {
            try {
                HttpURLConnection cc = (HttpURLConnection) new URL(c.url).openConnection();
                cc.setConnectTimeout(4000);
                cc.setReadTimeout(20_000);
                if (!rangeHdr.isEmpty()) cc.setRequestProperty("Range", rangeHdr);
                int code = cc.getResponseCode();
                if (code == 200 || code == 206) return cc;
                cc.disconnect();
                cdnCache.remove(fileId);
            } catch (Throwable ignored) {
                cdnCache.remove(fileId);
            }
        }
        try {
            String encId = URLEncoder.encode(fileId, "UTF-8");
            String[] candidates = new String[]{
                "https://www.googleapis.com/drive/v3/files/" + encId + "?alt=media&supportsAllDrives=true",
                "https://drive.usercontent.google.com/download?id=" + encId + "&export=download&confirm=t"
            };
            for (String cand : candidates) {
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) new URL(cand).openConnection();
                    conn.setInstanceFollowRedirects(true);
                    conn.setConnectTimeout(6000);
                    conn.setReadTimeout(25_000);
                    if (!accessToken.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + accessToken);
                    if (!rangeHdr.isEmpty()) conn.setRequestProperty("Range", rangeHdr);
                    int code = conn.getResponseCode();
                    String ct = conn.getContentType() != null ? conn.getContentType().toLowerCase(Locale.US) : "";
                    if ((code == 200 || code == 206) && !ct.startsWith("text/html")) {
                        String finalUrl = conn.getURL() != null ? conn.getURL().toString() : "";
                        if (!finalUrl.isEmpty() && !finalUrl.equals(cand) && finalUrl.contains("googleusercontent.com")) {
                            cdnCache.put(fileId, new CachedCdn(finalUrl, System.currentTimeMillis() + CDN_TTL_MS));
                        }
                        return conn;
                    }
                    conn.disconnect();
                } catch (Throwable ignored) {
                    if (conn != null) try { conn.disconnect(); } catch (Throwable ignored2) {}
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String readLine(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        int prev = -1, cur;
        while ((cur = in.read()) != -1) {
            if (cur == '\n') {
                if (prev == '\r' && sb.length() > 0) sb.setLength(sb.length() - 1);
                return sb.toString();
            }
            sb.append((char) cur);
            prev = cur;
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    private static String extractParam(String target, String name) {
        int q = target.indexOf('?');
        if (q < 0) return "";
        for (String pair : target.substring(q + 1).split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && name.equals(pair.substring(0, eq))) {
                try { return URLDecoder.decode(pair.substring(eq + 1), "UTF-8"); } catch (Throwable ignored) {}
            }
        }
        return "";
    }
}
