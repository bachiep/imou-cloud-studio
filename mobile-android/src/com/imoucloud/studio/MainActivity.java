package com.imoucloud.studio;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Public International Android Edition of Imou Cloud Studio v1.2.0 (Bilingual EN / VI).
 * Zero hardcoded personal credentials — 100% open-source MIT, multi-brand (Imou, Dahua,
 * Hikvision, EZVIZ, Tapo, Reolink, ONVIF/RTSP, go2rtc/MediaMTX).
 * 4 Pro Tabs: Live Grid | 24h Timeline Playback | Drive Vault (>=80% Cleanup) | Setup & Personalization.
 * Signed by pachipdz (MIT License).
 */
public final class MainActivity extends Activity {
    private SetupStore store;
    private DriveStreamProxy streamProxy;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean isVi;
    private int activeTab = 0; // 0=Live, 1=Playback, 2=Drive Vault, 3=Setup
    private List<CloudApiClient.DriveFileRow> cachedDriveFiles = new ArrayList<>();
    private CloudApiClient.DriveQuotaState cachedQuota = null;
    private HostV1Client.TimelineDay cachedHostTimeline = null;
    private int vaultPageLimit = 8;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new SetupStore(this);
        streamProxy = new DriveStreamProxy();
        String savedLang = store.getLang();
        if ("vi".equals(savedLang)) isVi = true;
        else if ("en".equals(savedLang)) isVi = false;
        else isVi = Locale.getDefault().getLanguage().toLowerCase(Locale.US).startsWith("vi");
        if (!store.isSetupCompleted()) activeTab = 3;
        renderUi();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (streamProxy != null) streamProxy.shutdown();
    }

    private String tr(String en, String vi) {
        return isVi ? vi : en;
    }

    private int accentColor() {
        try { return Color.parseColor(store.getAccentHex()); } catch (Throwable ignored) { return Color.parseColor("#EA580C"); }
    }

    private void renderUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#F8FAFC"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(16), dp(12), dp(28));

        // Header
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(store.getWorkspaceName());
        title.setTextColor(Color.parseColor("#0F172A"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnLang = makeSmallBtn(isVi ? "VI → EN" : "EN → VI", false);
        btnLang.setPadding(dp(10), dp(4), dp(10), dp(4));
        btnLang.setOnClickListener(v -> {
            isVi = !isVi;
            store.setLang(isVi ? "vi" : "en");
            renderUi();
        });
        top.addView(btnLang);
        root.addView(top);

        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        boolean sdkReady = ImouNativeSdkHelper.ensureLoaded();
        TextView sub = new TextView(this);
        sub.setText(tr(
            "v4.0.0 · " + (sdkReady ? "Native Imou SDK READY" : "RTSP/ONVIF") + " · " + cores + " CPU · pachipdz",
            "v4.0.0 · " + (sdkReady ? "Imou SDK gốc SẴN SÀNG" : "RTSP/ONVIF") + " · " + cores + " CPU · pachipdz"
        ));
        sub.setTextColor(Color.parseColor("#64748B"));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        sub.setPadding(0, dp(2), 0, dp(10));
        root.addView(sub);

        // 4-Tab Unified Segmented Navigation
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setPadding(dp(3), dp(3), dp(3), dp(3));
        GradientDrawable navBg = new GradientDrawable();
        navBg.setCornerRadius(dp(12));
        navBg.setColor(Color.parseColor("#E2E8F0"));
        nav.setBackground(navBg);
        String[] tabNames = new String[]{
            tr("Live", "Trực tiếp"),
            tr("24h", "Xem lại"),
            tr("Drive", "Kho Drive"),
            tr("Setup", "Thiết lập")
        };
        for (int i = 0; i < tabNames.length; i++) {
            final int idx = i;
            Button tb = makeSmallBtn(tabNames[i], activeTab == idx);
            tb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (i > 0) tlp.setMargins(dp(3), 0, 0, 0);
            tb.setLayoutParams(tlp);
            tb.setOnClickListener(v -> {
                if (activeTab != idx) {
                    activeTab = idx;
                    renderUi();
                }
            });
            nav.addView(tb);
        }
        LinearLayout.LayoutParams navLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        navLp.setMargins(0, 0, 0, dp(12));
        root.addView(nav, navLp);

        if (activeTab == 0) renderLiveTab(root);
        else if (activeTab == 1) renderPlaybackTab(root);
        else if (activeTab == 2) renderDriveVaultTab(root);
        else renderSetupTab(root);

        scroll.addView(root);
        setContentView(scroll);
    }

    private void renderLiveTab(LinearLayout root) {
        LinearLayout card = makeCard();
        LinearLayout liveHead = new LinearLayout(this);
        liveHead.setOrientation(LinearLayout.HORIZONTAL);
        liveHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView lhTitle = makeHeading(tr("Live Multi-Brand Cameras (RTSP / HLS / go2rtc)", "Xem Trực Tiếp Đa Hãng (RTSP / HLS / go2rtc)"));
        liveHead.addView(lhTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button btnRotate = makeSmallBtn("[ ]", false);
        btnRotate.setOnClickListener(v -> {
            boolean isLand = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            setRequestedOrientation(isLand ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        });
        liveHead.addView(btnRotate);
        card.addView(liveHead);

        VideoView livePlayer = new VideoView(this);
        livePlayer.setBackgroundColor(Color.parseColor("#0B1120"));
        livePlayer.setVisibility(View.GONE);
        livePlayer.setMediaController(new MediaController(this));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(230));
        plp.setMargins(0, dp(6), 0, dp(10));
        card.addView(livePlayer, plp);

        TextView tvLiveInfo = makeStatus();
        card.addView(tvLiveInfo);

        if (!store.getPcHostUrl().isEmpty()) {
            TextView tvHost = makeStatus();
            tvHost.setTextColor(Color.parseColor("#475569"));
            tvHost.setText(tr("Checking PC Host Queue & Watchdog...", "Đang kiểm tra trạng thái PC Host..."));
            card.addView(tvHost);
            new Thread(() -> {
                String stLine = HostV1Client.fetchSystemStatusLine(store.getPcHostUrl(), store.getPcHostToken());
                if (!stLine.isEmpty()) handler.post(() -> tvHost.setText(stLine));
            }).start();
        }

        livePlayer.setOnPreparedListener(mp -> {
            tvLiveInfo.setTextColor(Color.parseColor("#16A34A"));
            tvLiveInfo.setText(tr("Live stream playing.", "Đang phát trực tiếp."));
        });
        livePlayer.setOnErrorListener((mp, what, extra) -> {
            tvLiveInfo.setTextColor(Color.parseColor("#DC2626"));
            tvLiveInfo.setText(tr(
                "Stream failed (code " + what + "/" + extra + "). Check RTSP/HLS URL or pair PC Host.",
                "Không thể phát (mã " + what + "/" + extra + "). Kiểm tra link RTSP/HLS hoặc ghép PC Host."
            ));
            return true;
        });

        try {
            JSONArray cams = new JSONArray(store.getSavedCamerasJson());
            if (cams.length() == 0) {
                tvLiveInfo.setText(tr(
                    "No cameras added yet. Go to Setup to add Imou, Dahua, Hikvision, EZVIZ, Tapo, Reolink, or scan LAN.",
                    "Chưa có camera nào. Hãy vào tab Thiết lập để thêm Imou, Dahua, Hikvision, EZVIZ, Tapo hoặc quét LAN."
                ));
            } else {
                for (int i = 0; i < cams.length(); i++) {
                    JSONObject c = cams.optJSONObject(i);
                    if (c == null) continue;
                    String name = c.optString("name", "Camera " + (i + 1));
                    String brand = c.optString("brand", "RTSP").toUpperCase(Locale.US);
                    String url = c.optString("url", "");
                    Button camBtn = makeSmallBtn("▶ " + name + " · [" + brand + "]", false);
                    camBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    camBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    clp.setMargins(0, dp(6), 0, 0);
                    camBtn.setLayoutParams(clp);
                    camBtn.setOnClickListener(v -> {
                        if (url.isEmpty()) {
                            Toast.makeText(this, tr("Missing RTSP/HLS URL", "Chưa có đường dẫn RTSP/HLS"), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        tvLiveInfo.setTextColor(Color.parseColor("#0F172A"));
                        tvLiveInfo.setText(tr("Connecting: ", "Đang kết nối: ") + name);
                        livePlayer.setVisibility(View.VISIBLE);
                        livePlayer.setVideoURI(Uri.parse(url));
                        livePlayer.start();
                    });
                    final int camIdx = i;
                    camBtn.setOnLongClickListener(v -> {
                        new AlertDialog.Builder(this)
                            .setTitle(tr("Remove Camera?", "Xóa Camera?"))
                            .setMessage(tr("Remove \"" + name + "\" from your list?", "Xóa \"" + name + "\" khỏi danh sách?"))
                            .setPositiveButton(tr("Remove", "Xóa"), (dlg, which) -> {
                                try {
                                    JSONArray next = new JSONArray();
                                    for (int j = 0; j < cams.length(); j++) {
                                        if (j != camIdx) next.put(cams.get(j));
                                    }
                                    store.setSavedCamerasJson(next.toString());
                                    Toast.makeText(this, tr("Removed camera: ", "Đã xóa camera: ") + name, Toast.LENGTH_SHORT).show();
                                    renderUi();
                                } catch (Throwable ignored) {}
                            })
                            .setNegativeButton(tr("Cancel", "Hủy"), null)
                            .show();
                        return true;
                    });
                    card.addView(camBtn);
                }
            }
        } catch (Throwable ignored) {}

        root.addView(card);
    }

    private void renderPlaybackTab(LinearLayout root) {
        LinearLayout card = makeCard();
        card.addView(makeHeading(tr("24h Interactive Playback Timeline", "Thanh Tua Xem Lại 24 Giờ")));

        VideoView player = new VideoView(this);
        player.setVisibility(View.GONE);
        player.setMediaController(new MediaController(this));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220));
        plp.setMargins(0, dp(4), 0, dp(8));
        card.addView(player, plp);

        TextView tvClock = makeStatus();
        tvClock.setText("12:00 · Google Drive");
        tvClock.setTextColor(Color.parseColor("#0F172A"));
        tvClock.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tvClock);

        player.setOnErrorListener((mp, what, extra) -> {
            tvClock.setTextColor(Color.parseColor("#DC2626"));
            tvClock.setText(tr("Playback error (" + what + "/" + extra + "). Refresh Drive token.", "Lỗi phát (" + what + "/" + extra + "). Làm mới Kho Drive."));
            return true;
        });

        // Parse real modifiedTime (YYYY-MM-DDTHH:MM:SSZ) into actual 30-min slots (0..47)
        final List<CloudApiClient.DriveFileRow> chronoFiles = new ArrayList<>(cachedDriveFiles);
        chronoFiles.sort((a, b) -> {
            String ma = a.modifiedTime != null ? a.modifiedTime : "";
            String mb = b.modifiedTime != null ? b.modifiedTime : "";
            return ma.compareTo(mb);
        });
        final int[] fileMinutes = new int[chronoFiles.size()];
        boolean[] slots = new boolean[48];
        for (int i = 0; i < chronoFiles.size(); i++) {
            int m = parseMinuteOfDay(chronoFiles.get(i).modifiedTime);
            fileMinutes[i] = m;
            if (m >= 0 && m < 1440) {
                slots[Math.min(47, m / 30)] = true;
            }
        }

        TimelineBarView tlBar = new TimelineBarView(this);
        tlBar.setAccentColor(accentColor());
        tlBar.setCoveredSlots(slots);
        tlBar.setOnScrubListener(min -> {
            tvClock.setTextColor(Color.parseColor("#0F172A"));
            tvClock.setText(String.format(Locale.US, "%02d:%02d", min / 60, min % 60));
            if (cachedHostTimeline != null && cachedHostTimeline.ok && !cachedHostTimeline.segments.isEmpty()) {
                HostV1Client.VodSegment best = cachedHostTimeline.segments.get(0);
                int bestDiff = Integer.MAX_VALUE;
                for (HostV1Client.VodSegment s : cachedHostTimeline.segments) {
                    int segMin = (int) (((s.startTs % 86400L) + 86400L) % 86400L) / 60;
                    int diff = Math.abs(segMin - min);
                    if (diff < bestDiff) {
                        bestDiff = diff;
                        best = s;
                    }
                }
                tvClock.setText(String.format(Locale.US, "%02d:%02d · %s [%s]", min / 60, min % 60, best.camName, best.status));
                player.setVisibility(View.VISIBLE);
                player.setVideoURI(Uri.parse(best.streamUrl));
                player.start();
                return;
            }
            if (!chronoFiles.isEmpty()) {
                int bestIdx = 0;
                int bestDiff = Integer.MAX_VALUE;
                for (int i = 0; i < chronoFiles.size(); i++) {
                    int diff = Math.abs(fileMinutes[i] - min);
                    if (diff < bestDiff) {
                        bestDiff = diff;
                        bestIdx = i;
                    }
                }
                CloudApiClient.DriveFileRow chosen = chronoFiles.get(bestIdx);
                tvClock.setText(String.format(Locale.US, "%02d:%02d · %s", min / 60, min % 60, chosen.name));
                String url = streamProxy.buildStreamUrl(chosen.id);
                if (!url.isEmpty()) {
                    player.setVisibility(View.VISIBLE);
                    player.setVideoURI(Uri.parse(url));
                    player.start();
                }
            }
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        tlp.setMargins(0, dp(6), 0, dp(6));
        card.addView(tlBar, tlp);

        // Unified Transport Row (-30s | -15s | +15s | +30s)
        LinearLayout tRow = new LinearLayout(this);
        tRow.setOrientation(LinearLayout.HORIZONTAL);
        int[] deltas = new int[]{-30, -15, 15, 30};
        String[] dLbls = new String[]{"-30s", "-15s", "+15s", "+30s"};
        for (int i = 0; i < deltas.length; i++) {
            final int d = deltas[i];
            Button sb = makeSmallBtn(dLbls[i], false);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (i > 0) slp.setMargins(dp(4), 0, 0, 0);
            sb.setLayoutParams(slp);
            sb.setOnClickListener(v -> {
                if (player.getVisibility() == View.VISIBLE) {
                    int target = Math.max(0, player.getCurrentPosition() + d * 1000);
                    player.seekTo(target);
                }
            });
            tRow.addView(sb);
        }
        card.addView(tRow);

        // Optional PC Host Unified v3.0 Per-Camera 24h Catalog Sync with Visual Calendar Picker
        if (!store.getPcHostUrl().isEmpty()) {
            Calendar cal = Calendar.getInstance();
            final String[] pickedDate = new String[]{
                String.format(Locale.US, "%04d-%02d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
            };
            LinearLayout dateRow = new LinearLayout(this);
            dateRow.setOrientation(LinearLayout.HORIZONTAL);
            Button btnCal = makeSmallBtn("📅 " + pickedDate[0], false);
            Button btnPcTl = makeSmallBtn(tr("Sync PC 24h", "Đồng bộ 24h"), true);
            dateRow.addView(btnCal, new LinearLayout.LayoutParams(0, dp(40), 1f));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            dlp.setMargins(dp(8), 0, 0, 0);
            dateRow.addView(btnPcTl, dlp);
            LinearLayout.LayoutParams drLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            drLp.setMargins(0, dp(8), 0, 0);
            card.addView(dateRow, drLp);

            btnCal.setOnClickListener(v -> {
                Calendar now = Calendar.getInstance();
                new DatePickerDialog(this, (view, y, m, d) -> {
                    pickedDate[0] = String.format(Locale.US, "%04d-%02d-%02d", y, m + 1, d);
                    btnCal.setText("📅 " + pickedDate[0]);
                }, now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH)).show();
            });
            btnPcTl.setOnClickListener(v -> {
                String d = pickedDate[0];
                tvClock.setText(tr("Syncing PC Catalog...", "Đang tải Catalog từ PC Host..."));
                new Thread(() -> {
                    HostV1Client.TimelineDay day = HostV1Client.fetchTimeline(
                        store.getPcHostUrl(), store.getPcHostToken(), "all", d);
                    cachedHostTimeline = day;
                    handler.post(() -> {
                        tvClock.setText(day.message);
                        if (day.ok) {
                            tlBar.setCoveredSlots(day.slots30m);
                            if (!day.segments.isEmpty()) {
                                player.setVisibility(View.VISIBLE);
                                player.setVideoURI(Uri.parse(day.segments.get(0).streamUrl));
                                player.start();
                            }
                        }
                    });
                }).start();
            });
        }

        if (cachedDriveFiles.isEmpty()) {
            Button btnSync = makeBtn(tr("Load Drive Timeline", "Tải danh sách Kho Drive"), cachedHostTimeline == null);
            btnSync.setOnClickListener(v -> {
                activeTab = 2;
                renderUi();
            });
            card.addView(btnSync);
        }
        root.addView(card);
    }

    private void renderDriveVaultTab(LinearLayout root) {
        LinearLayout card = makeCard();
        card.addView(makeHeading(tr("Google Drive Vault & >=80% Cleanup", "Kho Drive & Cảnh báo dọn dẹp >=80%")));

        TextView tvQuota = makeStatus();
        tvQuota.setText(cachedQuota != null
            ? String.format(Locale.US, "Drive: %.1f / %.1f GB (%.1f%%)", cachedQuota.usageBytes / 1e9, cachedQuota.limitBytes / 1e9, cachedQuota.usagePercent)
            : tr("Tap Refresh to load Drive quota & recordings.", "Chạm Làm mới để tải dung lượng & danh sách video."));
        card.addView(tvQuota);

        EditText etCleanDate = makeInput(tr("Delete date (YYYY-MM-DD)", "Ngày muốn xóa (YYYY-MM-DD)"), "", false);
        card.addView(etCleanDate);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btnLoad = makeSmallBtn(tr("Refresh Vault", "Làm mới Kho"), true);
        Button btnClean = makeSmallBtn(tr("Clean Date", "Xóa ngày này"), false);
        actionRow.addView(btnLoad, new LinearLayout.LayoutParams(0, dp(40), 1f));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        clp.setMargins(dp(8), 0, 0, 0);
        actionRow.addView(btnClean, clp);
        card.addView(actionRow);

        VideoView player = new VideoView(this);
        player.setVisibility(View.GONE);
        player.setMediaController(new MediaController(this));
        player.setOnErrorListener((mp, what, extra) -> {
            tvQuota.setTextColor(Color.parseColor("#DC2626"));
            tvQuota.setText(tr("Video playback error (" + what + "/" + extra + "). Tap Refresh Vault.", "Lỗi phát video (" + what + "/" + extra + "). Chạm Làm mới Kho."));
            return true;
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220));
        plp.setMargins(0, dp(10), 0, dp(6));
        card.addView(player, plp);

        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(8), 0, 0);
        card.addView(listBox);

        Runnable renderRows = () -> {
            listBox.removeAllViews();
            int max = Math.min(vaultPageLimit, cachedDriveFiles.size());
            for (int i = 0; i < max; i++) {
                CloudApiClient.DriveFileRow f = cachedDriveFiles.get(i);
                Button rowBtn = makeSmallBtn(
                    String.format(Locale.US, "▶ %s (%.1f MB)", f.name, f.sizeBytes / (1024.0 * 1024.0)),
                    false
                );
                rowBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                rowBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.setMargins(0, dp(4), 0, 0);
                rowBtn.setLayoutParams(rlp);
                rowBtn.setOnClickListener(rv -> {
                    String url = streamProxy.buildStreamUrl(f.id);
                    if (!url.isEmpty()) {
                        player.setVisibility(View.VISIBLE);
                        player.setVideoURI(Uri.parse(url));
                        player.start();
                    }
                });
                listBox.addView(rowBtn);
            }
            if (cachedDriveFiles.size() > vaultPageLimit) {
                Button more = makeSmallBtn(tr("Show more ▾", "Mở rộng thêm ▾"), false);
                more.setOnClickListener(mv -> {
                    vaultPageLimit += 20;
                    renderUi();
                });
                listBox.addView(more);
            }
        };
        if (!cachedDriveFiles.isEmpty()) renderRows.run();

        btnLoad.setOnClickListener(v -> {
            tvQuota.setText(tr("Loading Drive quota & videos...", "Đang tải dung lượng & danh sách Drive..."));
            new Thread(() -> {
                String tok = CloudApiClient.fetchDriveAccessToken(
                    store.getDriveClientId(), store.getDriveClientSecret(), store.getDriveRefreshToken());
                if (tok.isEmpty()) {
                    handler.post(() -> tvQuota.setText(tr("Configure Google Drive in Setup tab first.", "Hãy cấu hình Google Drive ở tab Thiết lập trước.")));
                    return;
                }
                streamProxy.setAccessToken(tok);
                CloudApiClient.DriveQuotaState q = CloudApiClient.fetchDriveQuota(tok);
                List<CloudApiClient.DriveFileRow> files = CloudApiClient.listDriveMp4s(tok);
                cachedQuota = q;
                cachedDriveFiles = files;
                vaultPageLimit = 8;
                handler.post(() -> {
                    double usedGb = q.usageBytes / (1024.0 * 1024.0 * 1024.0);
                    double limGb = q.limitBytes / (1024.0 * 1024.0 * 1024.0);
                    String qText = String.format(Locale.US, "Drive: %.1f / %.1f GB (%.1f%%)%s",
                        usedGb, limGb, q.usagePercent,
                        q.needsCleanup ? tr(" · WARNING >=80% CLEANUP RECOMMENDED!", " · CẢNH BÁO >=80%: NÊN DỌN DẸP!") : "");
                    tvQuota.setText(qText);
                    tvQuota.setTextColor(q.needsCleanup ? Color.parseColor("#DC2626") : Color.parseColor("#0F172A"));
                    renderRows.run();
                });
            }).start();
        });

        btnClean.setOnClickListener(v -> {
            String ymd = etCleanDate.getText().toString().trim();
            if (ymd.isEmpty()) {
                Toast.makeText(this, tr("Enter date YYYY-MM-DD first.", "Nhập ngày YYYY-MM-DD trước."), Toast.LENGTH_SHORT).show();
                return;
            }
            new AlertDialog.Builder(this)
                .setTitle(tr("Permanently Delete Drive Videos?", "Xóa vĩnh viễn video trên Drive?"))
                .setMessage(tr(
                    "All MP4 recordings matching \"" + ymd + "\" will be permanently deleted from Google Drive. This cannot be undone.",
                    "Toàn bộ video MP4 khớp ngày \"" + ymd + "\" sẽ bị xóa vĩnh viễn khỏi Google Drive và không thể hoàn tác."
                ))
                .setPositiveButton(tr("Delete Permanently", "Xóa vĩnh viễn"), (dlg, which) -> {
                    tvQuota.setText(tr("Cleaning up...", "Đang dọn dẹp Drive..."));
                    new Thread(() -> {
                        String tok = CloudApiClient.fetchDriveAccessToken(
                            store.getDriveClientId(), store.getDriveClientSecret(), store.getDriveRefreshToken());
                        CloudApiClient.SimpleResult res = CloudApiClient.cleanupDriveByDate(tok, ymd);
                        handler.post(() -> {
                            Toast.makeText(this, res.message, Toast.LENGTH_LONG).show();
                            tvQuota.setText(res.message);
                        });
                    }).start();
                })
                .setNegativeButton(tr("Cancel", "Hủy"), null)
                .show();
        });

        root.addView(card);
    }

    private void renderSetupTab(LinearLayout root) {
        // Card 1: Personalization
        LinearLayout pCard = makeCard();
        pCard.addView(makeHeading(tr("1. Personalize App", "1. Cá nhân hóa ứng dụng")));
        EditText etWs = makeInput(tr("Workspace Name", "Tên hệ thống của bạn"), store.getWorkspaceName(), false);
        Spinner spAccent = new Spinner(this);
        String[] accLabels = new String[]{"Orange (#EA580C)", "Blue (#2563EB)", "Emerald (#059669)", "Slate (#334155)"};
        String[] accHexes = new String[]{"#EA580C", "#2563EB", "#059669", "#334155"};
        spAccent.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, accLabels));
        String curHex = store.getAccentHex();
        for (int i = 0; i < accHexes.length; i++) {
            if (accHexes[i].equalsIgnoreCase(curHex)) {
                spAccent.setSelection(i);
                break;
            }
        }
        pCard.addView(etWs);
        pCard.addView(spAccent);
        Button btnSaveP = makeBtn(tr("Apply Name & Color", "Áp dụng tên & màu"), true);
        btnSaveP.setOnClickListener(v -> {
            String n = etWs.getText().toString().trim();
            store.setWorkspaceName(n.isEmpty() ? "Imou Cloud Studio" : n);
            store.setAccentHex(accHexes[spAccent.getSelectedItemPosition()]);
            store.markSetupCompleted(true);
            renderUi();
        });
        pCard.addView(btnSaveP);
        root.addView(pCard);

        // Card 2: Multi-Brand Camera Add + Smart LAN Scan
        LinearLayout camCard = makeCard();
        camCard.addView(makeHeading(tr("2. Add Multi-Brand Camera (Unlimited)", "2. Thêm Camera Đa Hãng (Không giới hạn)")));
        Spinner spBrand = new Spinner(this);
        String[] brands = new String[]{"Imou", "Dahua", "Hikvision", "EZVIZ", "TP-Link Tapo", "Reolink", "go2rtc / ONVIF"};
        spBrand.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, brands));
        camCard.addView(spBrand);
        EditText etCamName = makeInput(tr("Camera Name", "Tên Camera"), "", false);
        EditText etCamUrl = makeInput("rtsp://admin:pass@192.168.1.50:554/cam/realmonitor?channel=1&subtype=0", "", false);
        camCard.addView(etCamName);
        camCard.addView(etCamUrl);
        TextView tvCamSt = makeStatus();
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btnAddCam = makeSmallBtn(tr("+ Add Camera", "+ Thêm Camera"), true);
        Button btnScan = makeSmallBtn(tr("Smart LAN Scan", "Quét LAN"), false);
        btnRow.addView(btnAddCam, new LinearLayout.LayoutParams(0, dp(40), 1f));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        slp.setMargins(dp(8), 0, 0, 0);
        btnRow.addView(btnScan, slp);
        camCard.addView(btnRow);
        camCard.addView(tvCamSt);

        btnAddCam.setOnClickListener(v -> {
            String u = etCamUrl.getText().toString().trim();
            if (u.isEmpty()) {
                tvCamSt.setText(tr("Enter RTSP or HLS URL first.", "Hãy nhập link RTSP hoặc HLS."));
                return;
            }
            try {
                JSONArray arr = new JSONArray(store.getSavedCamerasJson());
                JSONObject obj = new JSONObject();
                obj.put("name", etCamName.getText().toString().trim().isEmpty() ? ("Camera " + (arr.length() + 1)) : etCamName.getText().toString().trim());
                obj.put("brand", brands[spBrand.getSelectedItemPosition()]);
                obj.put("url", u);
                arr.put(obj);
                store.setSavedCamerasJson(arr.toString());
                store.markSetupCompleted(true);
                tvCamSt.setText(tr("Saved camera (" + arr.length() + " total).", "Đã lưu camera (tổng " + arr.length() + ")."));
                tvCamSt.setTextColor(Color.parseColor("#16A34A"));
            } catch (Throwable ignored) {}
        });

        btnScan.setOnClickListener(v -> {
            tvCamSt.setText(tr("Scanning LAN ONVIF/Imou...", "Đang quét camera LAN..."));
            new Thread(() -> {
                List<String> found = CloudApiClient.discoverLanCamerasOnvif();
                handler.post(() -> {
                    if (found.isEmpty()) {
                        tvCamSt.setText(tr("No ONVIF camera responded on LAN.", "Không tìm thấy camera ONVIF trên LAN."));
                    } else {
                        String firstIp = found.get(0).split(" ")[0];
                        etCamUrl.setText("rtsp://admin:SafetyCode@" + firstIp + ":554/cam/realmonitor?channel=1&subtype=0");
                        tvCamSt.setText(tr("Found " + found.size() + ": " + found.get(0), "Tìm thấy " + found.size() + ": " + found.get(0)));
                        tvCamSt.setTextColor(Color.parseColor("#16A34A"));
                    }
                });
            }).start();
        });
        root.addView(camCard);

        // Card 3: Imou OpenAPI & PC Host Pair
        LinearLayout imouCard = makeCard();
        imouCard.addView(makeHeading(tr("3. Imou OpenAPI & PC Rust Host", "3. Imou OpenAPI & Máy chủ PC Rust")));
        Spinner spRegion = new Spinner(this);
        String[] regions = new String[]{"sg", "us", "eu", "cn"};
        String[] regionLabels = new String[]{"Singapore (SG / Global)", "United States (US)", "Europe (EU)", "China (CN)"};
        spRegion.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, regionLabels));
        imouCard.addView(spRegion);
        EditText etAppId = makeInput("Imou OpenAPI AppId", store.getImouAppId(), false);
        EditText etAppSec = makeInput("Imou OpenAPI AppSecret", store.getImouAppSecret(), true);
        EditText etPcUrl = makeInput("PC Host URL (http://192.168.1.100:18088)", store.getPcHostUrl(), false);
        EditText etPcTok = makeInput("PC Host Token (X-Imou-Token)", store.getPcHostToken(), true);
        EditText etPairJson = makeInput(tr("1-Tap Pair: Paste JSON payload from PC Mobile Pair tab", "Ghép nhanh 1 chạm: Dán mã JSON từ tab Mobile Pair trên PC"), "", false);
        Button btnFillPair = makeSmallBtn(tr("Auto-fill Pair Payload", "Tự điền từ mã ghép đôi"), false);
        btnFillPair.setOnClickListener(v -> {
            HostV1Client.PairPayload p = HostV1Client.parsePairPayload(etPairJson.getText().toString());
            if (p != null) {
                etPcUrl.setText(p.url);
                etPcTok.setText(p.token);
                if (!p.workspace.isEmpty()) store.setWorkspaceName(p.workspace);
                Toast.makeText(this, tr("Filled PC Host URL & Token!", "Đã tự điền PC Host & Token!"), Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, tr("Invalid Pair JSON payload.", "Mã JSON ghép đôi không hợp lệ."), Toast.LENGTH_SHORT).show();
            }
        });
        imouCard.addView(etAppId);
        imouCard.addView(etAppSec);
        imouCard.addView(etPairJson);
        imouCard.addView(btnFillPair);
        imouCard.addView(etPcUrl);
        imouCard.addView(etPcTok);
        TextView tvImou = makeStatus();
        Button btnSaveApi = makeBtn(tr("Verify & Import Cameras", "Xác minh & Nhập Camera"), false);
        btnSaveApi.setOnClickListener(v -> {
            String reg = regions[spRegion.getSelectedItemPosition()];
            String aid = etAppId.getText().toString().trim();
            String asec = etAppSec.getText().toString().trim();
            String pu = etPcUrl.getText().toString().trim();
            String pt = etPcTok.getText().toString().trim();
            tvImou.setText(tr("Connecting...", "Đang kết nối..."));
            new Thread(() -> {
                CloudApiClient.SimpleResult res = !pu.isEmpty()
                    ? CloudApiClient.testPcHostConnection(pu, pt)
                    : CloudApiClient.connectImouOpenApi(reg, aid, asec);
                int imported = 0;
                if (res.ok) {
                    if (!pu.isEmpty()) store.savePcHost(pu, pt);
                    else store.saveImou("openapi", reg, "", aid, asec);
                    imported = importCamerasFromItems(res.items);
                    store.markSetupCompleted(true);
                }
                final int impCount = imported;
                handler.post(() -> {
                    String extra = impCount > 0 ? tr(" (+" + impCount + " added to Live)", " (+" + impCount + " đã thêm vào Live)") : "";
                    tvImou.setText(res.message + extra);
                    tvImou.setTextColor(res.ok ? Color.parseColor("#16A34A") : Color.parseColor("#DC2626"));
                });
            }).start();
        });
        imouCard.addView(btnSaveApi);
        imouCard.addView(tvImou);
        root.addView(imouCard);

        // Card 4: Google Drive & Telegram
        LinearLayout drvCard = makeCard();
        drvCard.addView(makeHeading(tr("4. Google Drive & Telegram Bot", "4. Google Drive & Bot Telegram")));
        EditText etRclone = makeInput(tr("Optional: Paste rclone.conf snippet to auto-fill", "Tùy chọn: Dán nội dung rclone.conf để tự điền"), "", false);
        etRclone.setSingleLine(false);
        etRclone.setMaxLines(3);
        Button btnParseRclone = makeSmallBtn(tr("Auto-fill from rclone.conf", "Tự điền từ rclone.conf"), false);
        EditText etCid = makeInput("Google OAuth Client ID", store.getDriveClientId(), false);
        EditText etSec = makeInput("Google OAuth Client Secret", store.getDriveClientSecret(), true);
        EditText etRt = makeInput("Google OAuth Refresh Token", store.getDriveRefreshToken(), true);
        EditText etTgTok = makeInput("Telegram Bot Token (optional)", store.getTgBotToken(), true);
        EditText etTgChat = makeInput("Telegram Chat ID (optional)", store.getTgChatId(), false);
        btnParseRclone.setOnClickListener(v -> {
            String[] parsed = CloudApiClient.parseRcloneConf(etRclone.getText().toString());
            if (!parsed[0].isEmpty()) etCid.setText(parsed[0]);
            if (!parsed[1].isEmpty()) etSec.setText(parsed[1]);
            if (!parsed[2].isEmpty()) etRt.setText(parsed[2]);
            Toast.makeText(this,
                !parsed[2].isEmpty()
                    ? tr("Filled Drive OAuth from rclone.conf!", "Đã tự điền Drive OAuth từ rclone.conf!")
                    : tr("No refresh_token found in pasted text.", "Không tìm thấy refresh_token trong đoạn dán."),
                Toast.LENGTH_SHORT).show();
        });
        drvCard.addView(etRclone);
        drvCard.addView(btnParseRclone);
        drvCard.addView(etCid);
        drvCard.addView(etSec);
        drvCard.addView(etRt);
        drvCard.addView(etTgTok);
        drvCard.addView(etTgChat);
        TextView tvDrv = makeStatus();
        Button btnSaveCloud = makeBtn(tr("Verify Drive & Test Telegram", "Xác minh Drive & Gửi thử Telegram"), true);
        btnSaveCloud.setOnClickListener(v -> {
            String cid = etCid.getText().toString().trim();
            String csec = etSec.getText().toString().trim();
            String rt = etRt.getText().toString().trim();
            String ttok = etTgTok.getText().toString().trim();
            String tcid = etTgChat.getText().toString().trim();
            tvDrv.setText(tr("Verifying...", "Đang xác minh..."));
            new Thread(() -> {
                StringBuilder msg = new StringBuilder();
                boolean anyOk = false;
                if (!cid.isEmpty() && !rt.isEmpty()) {
                    CloudApiClient.SimpleResult dr = CloudApiClient.testDriveRefreshToken(cid, csec, rt);
                    if (dr.ok) { store.saveDrive(cid, csec, rt, store.getDriveFolderName()); anyOk = true; }
                    msg.append("Drive: ").append(dr.message);
                }
                if (!ttok.isEmpty() && !tcid.isEmpty()) {
                    CloudApiClient.SimpleResult trRes = CloudApiClient.testTelegramBot(ttok, tcid, "", isVi);
                    if (trRes.ok) { store.saveTelegram(ttok, tcid, ""); anyOk = true; }
                    if (msg.length() > 0) msg.append("\n");
                    msg.append("Telegram: ").append(trRes.message);
                }
                if (anyOk) store.markSetupCompleted(true);
                final String outMsg = msg.length() > 0 ? msg.toString() : tr("Enter Drive or Telegram credentials.", "Nhập thông tin Drive hoặc Telegram.");
                final boolean okFlag = anyOk;
                handler.post(() -> {
                    tvDrv.setText(outMsg);
                    tvDrv.setTextColor(okFlag ? Color.parseColor("#16A34A") : Color.parseColor("#DC2626"));
                });
            }).start();
        });
        drvCard.addView(btnSaveCloud);
        drvCard.addView(tvDrv);
        root.addView(drvCard);
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(Color.WHITE);
        bg.setStroke(dp(1), Color.parseColor("#E2E8F0"));
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(12));
        card.setLayoutParams(lp);
        return card;
    }

    private TextView makeHeading(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#0F172A"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, 0, 0, dp(6));
        return tv;
    }

    private EditText makeInput(String hint, String value, boolean secret) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(value);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        et.setInputType(secret ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD) : InputType.TYPE_CLASS_TEXT);
        return et;
    }

    private Button makeBtn(String label, boolean primary) {
        Button b = makeSmallBtn(label, primary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lp.setMargins(0, dp(8), 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private Button makeSmallBtn(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(primary ? Color.WHITE : Color.parseColor("#0F172A"));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(primary ? accentColor() : Color.parseColor("#F1F5F9"));
        b.setBackground(bg);
        return b;
    }

    private TextView makeStatus() {
        TextView tv = new TextView(this);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setPadding(0, dp(6), 0, 0);
        return tv;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private static int parseMinuteOfDay(String iso) {
        if (iso == null) return 720;
        int t = iso.indexOf('T');
        if (t > 0 && iso.length() >= t + 6) {
            try {
                int hh = Integer.parseInt(iso.substring(t + 1, t + 3));
                int mm = Integer.parseInt(iso.substring(t + 4, t + 6));
                if (hh >= 0 && hh < 24 && mm >= 0 && mm < 60) return hh * 60 + mm;
            } catch (Throwable ignored) {}
        }
        return 720;
    }

    private int importCamerasFromItems(List<String> items) {
        if (items == null || items.isEmpty()) return 0;
        int added = 0;
        try {
            JSONArray existing = new JSONArray(store.getSavedCamerasJson());
            for (String raw : items) {
                if (raw == null || raw.trim().isEmpty()) continue;
                JSONObject obj;
                if (raw.trim().startsWith("{")) {
                    obj = new JSONObject(raw);
                } else {
                    obj = new JSONObject();
                    obj.put("name", raw.trim());
                    obj.put("brand", "Imou");
                    obj.put("url", "");
                }
                String name = obj.optString("name", "");
                String url = obj.optString("url", "");
                boolean dup = false;
                for (int i = 0; i < existing.length(); i++) {
                    JSONObject e = existing.optJSONObject(i);
                    if (e == null) continue;
                    if ((!url.isEmpty() && url.equals(e.optString("url", "")))
                        || (!name.isEmpty() && name.equals(e.optString("name", "")))) {
                        if (!url.isEmpty() && e.optString("url", "").isEmpty()) {
                            e.put("url", url);
                        }
                        dup = true;
                        break;
                    }
                }
                if (!dup) {
                    existing.put(obj);
                    added++;
                }
            }
            store.setSavedCamerasJson(existing.toString());
        } catch (Throwable ignored) {}
        return added;
    }
}
