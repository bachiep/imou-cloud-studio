package com.imoucloud.studio;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Build;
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
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ScrollView;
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
 * Imou Cloud Studio v4.1.0 — Clean Material Design 3 Mobile UI (Bilingual VI / EN).
 * Minimal clicks, fixed bottom navigation bar, cinema dark player, 1-tap Add Camera modal,
 * 1-tap PC Host pairing, Visual Calendar 24h playback, and bundled Native Imou ARM64 SDK.
 */
public final class MainActivity extends Activity {
    private SetupStore store;
    private DriveStreamProxy streamProxy;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean isVi;
    private int activeTab = 0; // 0=Live, 1=24h, 2=Drive, 3=Settings
    private List<CloudApiClient.DriveFileRow> cachedDriveFiles = new ArrayList<>();
    private CloudApiClient.DriveQuotaState cachedQuota = null;
    private HostV1Client.TimelineDay cachedHostTimeline = null;
    private int vaultPageLimit = 10;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new SetupStore(this);
        streamProxy = new DriveStreamProxy();
        ImouNativeSdkHelper.ensureLoaded();
        String savedLang = store.getLang();
        if ("vi".equals(savedLang)) isVi = true;
        else if ("en".equals(savedLang)) isVi = false;
        else isVi = Locale.getDefault().getLanguage().toLowerCase(Locale.US).startsWith("vi");
        // Always open directly to clean Live view (never an overwhelming setup wall!)
        activeTab = 0;
        renderUi();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (streamProxy != null) streamProxy.shutdown();
    }

    private String tr(String en, String vi) { return isVi ? vi : en; }

    private int accentColor() {
        try { return Color.parseColor(store.getAccentHex()); } catch (Throwable ignored) { return Color.parseColor("#EA580C"); }
    }

    private void renderUi() {
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(Color.parseColor("#F4F6FA"));

        // Clean Top App Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.WHITE);
        topBar.setPadding(dp(16), dp(14), dp(12), dp(12));
        topBar.setElevation(dp(2));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(store.getWorkspaceName());
        title.setTextColor(Color.parseColor("#0F172A"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        TextView sub = new TextView(this);
        sub.setText(ImouNativeSdkHelper.ensureLoaded()
            ? tr("v4.1 · Imou SDK Ready", "v4.1 · Imou SDK sẵn sàng")
            : "v4.1 · Pro NVR");
        sub.setTextColor(Color.parseColor("#16A34A"));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        titleCol.addView(title);
        titleCol.addView(sub);
        topBar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnLang = makePillBtn(isVi ? "VI" : "EN", false);
        btnLang.setOnClickListener(v -> {
            isVi = !isVi;
            store.setLang(isVi ? "vi" : "en");
            renderUi();
        });
        topBar.addView(btnLang);

        Button btnAdd = makePillBtn("+ " + tr("Add", "Thêm"), true);
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        addLp.setMargins(dp(8), 0, 0, 0);
        btnAdd.setLayoutParams(addLp);
        btnAdd.setOnClickListener(v -> showQuickAddCameraDialog());
        topBar.addView(btnAdd);
        shell.addView(topBar);

        // Scrollable Body
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(14), dp(14), dp(18));

        if (activeTab == 0) renderLiveTab(body);
        else if (activeTab == 1) renderPlaybackTab(body);
        else if (activeTab == 2) renderDriveVaultTab(body);
        else renderSettingsTab(body);

        scroll.addView(body);
        shell.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Fixed Material Bottom Navigation Bar
        LinearLayout bottomNav = new LinearLayout(this);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setBackgroundColor(Color.WHITE);
        bottomNav.setPadding(dp(6), dp(6), dp(6), dp(8));
        bottomNav.setElevation(dp(8));
        String[] icons = new String[]{"📹", "🕒", "☁️", "⚙️"};
        String[] labels = new String[]{
            tr("Live", "Trực tiếp"),
            tr("24h", "Xem lại"),
            tr("Drive", "Kho Drive"),
            tr("Settings", "Cài đặt")
        };
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            boolean sel = activeTab == idx;
            LinearLayout tabItem = new LinearLayout(this);
            tabItem.setOrientation(LinearLayout.VERTICAL);
            tabItem.setGravity(Gravity.CENTER);
            tabItem.setPadding(dp(4), dp(6), dp(4), dp(6));
            if (sel) {
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(12));
                bg.setColor(Color.parseColor("#FFF7ED"));
                tabItem.setBackground(bg);
            }
            TextView tvIco = new TextView(this);
            tvIco.setText(icons[i]);
            tvIco.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            tvIco.setGravity(Gravity.CENTER);
            TextView tvLbl = new TextView(this);
            tvLbl.setText(labels[i]);
            tvLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            tvLbl.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tvLbl.setTextColor(sel ? accentColor() : Color.parseColor("#64748B"));
            tvLbl.setGravity(Gravity.CENTER);
            tabItem.addView(tvIco);
            tabItem.addView(tvLbl);
            tabItem.setOnClickListener(v -> {
                if (activeTab != idx) { activeTab = idx; renderUi(); }
            });
            bottomNav.addView(tabItem, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        shell.addView(bottomNav);
        setContentView(shell);
    }

    private void showQuickAddCameraDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(6));

        Button btnScan = makeFullBtn("🔍 " + tr("Scan Wi-Fi Cameras (1-Tap)", "Quét tìm Camera Wi-Fi (1 chạm)"), true);
        TextView tvScan = makeMutedText("");
        EditText etName = makeCleanInput(tr("Camera Name (e.g. Front Gate)", "Tên Camera (VD: Cổng trước)"), "", false);
        EditText etUrl = makeCleanInput("rtsp://admin:SafetyCode@192.168.1.50:554/...", "", false);

        box.addView(btnScan);
        box.addView(tvScan);
        box.addView(etName);
        box.addView(etUrl);

        btnScan.setOnClickListener(v -> {
            tvScan.setText(tr("Scanning Wi-Fi...", "Đang quét mạng Wi-Fi..."));
            new Thread(() -> {
                List<String> found = CloudApiClient.discoverLanCamerasOnvif();
                handler.post(() -> {
                    if (found.isEmpty()) {
                        tvScan.setText(tr("No ONVIF camera found — paste RTSP/HLS link below.", "Không thấy camera tự động — nhập link RTSP bên dưới."));
                    } else {
                        String ip = found.get(0).split(" ")[0];
                        etName.setText("Imou " + ip);
                        etUrl.setText("rtsp://admin:SafetyCode@" + ip + ":554/cam/realmonitor?channel=1&subtype=0");
                        tvScan.setText(tr("Found: ", "Tìm thấy: ") + found.get(0));
                        tvScan.setTextColor(Color.parseColor("#16A34A"));
                    }
                });
            }).start();
        });

        new AlertDialog.Builder(this)
            .setTitle(tr("Add Camera", "Thêm Camera mới"))
            .setView(box)
            .setPositiveButton(tr("Save", "Lưu"), (dlg, w) -> {
                String u = etUrl.getText().toString().trim();
                if (u.isEmpty()) return;
                try {
                    JSONArray arr = new JSONArray(store.getSavedCamerasJson());
                    JSONObject obj = new JSONObject();
                    obj.put("name", etName.getText().toString().trim().isEmpty() ? ("Camera " + (arr.length() + 1)) : etName.getText().toString().trim());
                    obj.put("brand", "Imou");
                    obj.put("url", u);
                    arr.put(obj);
                    store.setSavedCamerasJson(arr.toString());
                    store.markSetupCompleted(true);
                    renderUi();
                } catch (Throwable ignored) {}
            })
            .setNegativeButton(tr("Cancel", "Hủy"), null)
            .show();
    }

    private void renderLiveTab(LinearLayout body) {
        // Cinema Video Card
        LinearLayout playerCard = makeCard();
        playerCard.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout pHead = new LinearLayout(this);
        pHead.setOrientation(LinearLayout.HORIZONTAL);
        pHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView tvLiveInfo = new TextView(this);
        tvLiveInfo.setText(tr("Tap a camera below to watch live", "Chạm 1 camera bên dưới để xem trực tiếp"));
        tvLiveInfo.setTextColor(Color.parseColor("#334155"));
        tvLiveInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvLiveInfo.setTypeface(Typeface.DEFAULT_BOLD);
        pHead.addView(tvLiveInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button btnFs = makePillBtn("[ ]", false);
        btnFs.setOnClickListener(v -> {
            boolean isLand = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            setRequestedOrientation(isLand ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        });
        pHead.addView(btnFs);
        playerCard.addView(pHead);

        VideoView livePlayer = new VideoView(this);
        livePlayer.setBackgroundColor(Color.parseColor("#090D16"));
        livePlayer.setMediaController(new MediaController(this));
        livePlayer.setOnPreparedListener(mp -> {
            tvLiveInfo.setTextColor(Color.parseColor("#16A34A"));
            tvLiveInfo.setText(tr("● LIVE Playing", "● Đang phát trực tiếp"));
        });
        livePlayer.setOnErrorListener((mp, what, extra) -> {
            tvLiveInfo.setTextColor(Color.parseColor("#DC2626"));
            tvLiveInfo.setText(tr("Cannot play stream (" + what + "/" + extra + ")", "Không thể phát luồng (" + what + "/" + extra + ")"));
            return true;
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220));
        plp.setMargins(0, dp(8), 0, 0);
        playerCard.addView(livePlayer, plp);
        body.addView(playerCard);

        // Camera List / Empty Hero
        try {
            JSONArray cams = new JSONArray(store.getSavedCamerasJson());
            if (cams.length() == 0) {
                LinearLayout empty = makeCard();
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(20), dp(28), dp(20), dp(28));
                TextView eh = makeHeading(tr("No cameras yet", "Chưa có camera nào"));
                eh.setGravity(Gravity.CENTER);
                TextView ep = makeMutedText(tr(
                    "Tap + Add above to scan your Wi-Fi or pair with your PC Host in 1 tap.",
                    "Bấm nút + Thêm ở góc trên để quét camera Wi-Fi hoặc ghép đôi PC 1 chạm."
                ));
                ep.setGravity(Gravity.CENTER);
                Button bAdd = makeFullBtn("+ " + tr("Add Camera Now", "Thêm Camera ngay"), true);
                bAdd.setOnClickListener(v -> showQuickAddCameraDialog());
                empty.addView(eh);
                empty.addView(ep);
                empty.addView(bAdd);
                body.addView(empty);
            } else {
                for (int i = 0; i < cams.length(); i++) {
                    JSONObject c = cams.optJSONObject(i);
                    if (c == null) continue;
                    String name = c.optString("name", "Camera " + (i + 1));
                    String brand = c.optString("brand", "IMOU").toUpperCase(Locale.US);
                    String url = c.optString("url", "");
                    LinearLayout row = makeCard();
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(14), dp(12), dp(14), dp(12));
                    TextView tv = new TextView(this);
                    tv.setText("▶  " + name + "  ·  " + brand);
                    tv.setTextColor(Color.parseColor("#0F172A"));
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                    tv.setTypeface(Typeface.DEFAULT_BOLD);
                    row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    row.setOnClickListener(v -> {
                        if (url.isEmpty()) {
                            Toast.makeText(this, tr("Missing stream URL", "Chưa có link luồng"), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        tvLiveInfo.setTextColor(Color.parseColor("#0F172A"));
                        tvLiveInfo.setText(tr("Connecting: ", "Đang kết nối: ") + name);
                        livePlayer.setVideoURI(Uri.parse(url));
                        livePlayer.start();
                    });
                    final int camIdx = i;
                    row.setOnLongClickListener(v -> {
                        new AlertDialog.Builder(this)
                            .setTitle(tr("Remove Camera?", "Xóa Camera?"))
                            .setMessage(tr("Remove \"" + name + "\"?", "Xóa \"" + name + "\"?"))
                            .setPositiveButton(tr("Remove", "Xóa"), (dlg, w) -> {
                                try {
                                    JSONArray next = new JSONArray();
                                    for (int j = 0; j < cams.length(); j++) if (j != camIdx) next.put(cams.get(j));
                                    store.setSavedCamerasJson(next.toString());
                                    renderUi();
                                } catch (Throwable ignored) {}
                            })
                            .setNegativeButton(tr("Cancel", "Hủy"), null)
                            .show();
                        return true;
                    });
                    body.addView(row);
                }
            }
        } catch (Throwable ignored) {}
    }

    private void renderPlaybackTab(LinearLayout body) {
        LinearLayout card = makeCard();
        card.addView(makeHeading(tr("24h Timeline Playback", "Xem lại 24 Giờ")));

        VideoView player = new VideoView(this);
        player.setBackgroundColor(Color.parseColor("#090D16"));
        player.setMediaController(new MediaController(this));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(210));
        plp.setMargins(0, dp(6), 0, dp(8));
        card.addView(player, plp);

        TextView tvClock = new TextView(this);
        tvClock.setText("12:00");
        tvClock.setTextColor(Color.parseColor("#0F172A"));
        tvClock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvClock.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tvClock);

        player.setOnErrorListener((mp, what, extra) -> {
            tvClock.setTextColor(Color.parseColor("#DC2626"));
            tvClock.setText(tr("Playback error (" + what + "/" + extra + ")", "Lỗi phát (" + what + "/" + extra + ")"));
            return true;
        });

        final List<CloudApiClient.DriveFileRow> chronoFiles = new ArrayList<>(cachedDriveFiles);
        chronoFiles.sort((a, b) -> (a.modifiedTime != null ? a.modifiedTime : "").compareTo(b.modifiedTime != null ? b.modifiedTime : ""));
        final int[] fileMinutes = new int[chronoFiles.size()];
        boolean[] slots = new boolean[48];
        for (int i = 0; i < chronoFiles.size(); i++) {
            int m = parseMinuteOfDay(chronoFiles.get(i).modifiedTime);
            fileMinutes[i] = m;
            if (m >= 0 && m < 1440) slots[Math.min(47, m / 30)] = true;
        }
        if (cachedHostTimeline != null && cachedHostTimeline.ok) slots = cachedHostTimeline.slots30m;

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
                    if (diff < bestDiff) { bestDiff = diff; best = s; }
                }
                tvClock.setText(String.format(Locale.US, "%02d:%02d · %s", min / 60, min % 60, best.camName));
                player.setVideoURI(Uri.parse(best.streamUrl));
                player.start();
                return;
            }
            if (!chronoFiles.isEmpty()) {
                int bestIdx = 0, bestDiff = Integer.MAX_VALUE;
                for (int i = 0; i < chronoFiles.size(); i++) {
                    int diff = Math.abs(fileMinutes[i] - min);
                    if (diff < bestDiff) { bestDiff = diff; bestIdx = i; }
                }
                CloudApiClient.DriveFileRow chosen = chronoFiles.get(bestIdx);
                tvClock.setText(String.format(Locale.US, "%02d:%02d · %s", min / 60, min % 60, chosen.name));
                String url = streamProxy.buildStreamUrl(chosen.id);
                if (!url.isEmpty()) { player.setVideoURI(Uri.parse(url)); player.start(); }
            }
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        tlp.setMargins(0, dp(8), 0, dp(8));
        card.addView(tlBar, tlp);

        LinearLayout tRow = new LinearLayout(this);
        tRow.setOrientation(LinearLayout.HORIZONTAL);
        int[] deltas = new int[]{-30, -15, 15, 30};
        String[] dLbls = new String[]{"-30s", "-15s", "+15s", "+30s"};
        for (int i = 0; i < deltas.length; i++) {
            final int d = deltas[i];
            Button sb = makePillBtn(dLbls[i], false);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (i > 0) slp.setMargins(dp(4), 0, 0, 0);
            sb.setLayoutParams(slp);
            sb.setOnClickListener(v -> player.seekTo(Math.max(0, player.getCurrentPosition() + d * 1000)));
            tRow.addView(sb);
        }
        card.addView(tRow);

        Calendar cal = Calendar.getInstance();
        final String[] pickedDate = new String[]{
            String.format(Locale.US, "%04d-%02d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
        };
        LinearLayout dateRow = new LinearLayout(this);
        dateRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btnCal = makePillBtn("📅 " + pickedDate[0], false);
        Button btnSync = makePillBtn(tr("Sync 24h", "Tải 24h"), true);
        dateRow.addView(btnCal, new LinearLayout.LayoutParams(0, dp(40), 1f));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        dlp.setMargins(dp(8), 0, 0, 0);
        dateRow.addView(btnSync, dlp);
        LinearLayout.LayoutParams drLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        drLp.setMargins(0, dp(10), 0, 0);
        card.addView(dateRow, drLp);

        btnCal.setOnClickListener(v -> {
            Calendar now = Calendar.getInstance();
            new DatePickerDialog(this, (view, y, m, d) -> {
                pickedDate[0] = String.format(Locale.US, "%04d-%02d-%02d", y, m + 1, d);
                btnCal.setText("📅 " + pickedDate[0]);
            }, now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH)).show();
        });
        btnSync.setOnClickListener(v -> {
            if (!store.getPcHostUrl().isEmpty()) {
                tvClock.setText(tr("Syncing from PC Host...", "Đang tải từ máy tính..."));
                new Thread(() -> {
                    HostV1Client.TimelineDay day = HostV1Client.fetchTimeline(store.getPcHostUrl(), store.getPcHostToken(), "all", pickedDate[0]);
                    cachedHostTimeline = day;
                    handler.post(() -> {
                        tvClock.setText(day.message);
                        if (day.ok) tlBar.setCoveredSlots(day.slots30m);
                    });
                }).start();
            } else {
                activeTab = 2;
                renderUi();
            }
        });
        body.addView(card);
    }

    private void renderDriveVaultTab(LinearLayout body) {
        // On-Demand Sync Notification Control Card (User chooses when & how many threads!)
        LinearLayout syncCard = makeCard();
        syncCard.addView(makeHeading(tr("On-Demand Sync & Notification Bar", "Đồng bộ theo nhu cầu & Thanh thông báo")));
        TextView tvSyncSt = makeMutedText(CloudSyncService.isRunning
            ? CloudSyncService.latestSummary
            : tr("Sync is OFF. Tap Start whenever you want to sync.", "Đồng bộ đang TẮT. Bật bất cứ lúc nào bạn muốn."));
        syncCard.addView(tvSyncSt);

        // Thread Count Picker (1 | 2 | 3 | 4 threads)
        LinearLayout thRow = new LinearLayout(this);
        thRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int t = 1; t <= 4; t++) {
            final int threads = t;
            Button tb = makePillBtn(t + tr(" thr", " luồng"), CloudSyncService.configuredThreads == t);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (t > 1) tlp.setMargins(dp(4), 0, 0, 0);
            tb.setLayoutParams(tlp);
            tb.setOnClickListener(v -> {
                CloudSyncService.configuredThreads = threads;
                if (CloudSyncService.isRunning) {
                    Intent i = new Intent(this, CloudSyncService.class);
                    i.setAction(CloudSyncService.ACTION_START);
                    i.putExtra(CloudSyncService.EXTRA_THREADS, threads);
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
                }
                renderUi();
            });
            thRow.addView(tb);
        }
        syncCard.addView(thRow);

        Button btnToggleSync = makeFullBtn(
            CloudSyncService.isRunning
                ? tr("■ Stop Sync Notification", "■ Tắt đồng bộ trên thanh thông báo")
                : tr("▶ Start Sync (Show Notification Progress)", "▶ Bật đồng bộ ngay (Hiện tiến trình thông báo)"),
            !CloudSyncService.isRunning
        );
        btnToggleSync.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 33) {
                try { requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 411); } catch (Throwable ignored) {}
            }
            Intent svc = new Intent(this, CloudSyncService.class);
            if (CloudSyncService.isRunning) {
                svc.setAction(CloudSyncService.ACTION_STOP);
                startService(svc);
            } else {
                svc.setAction(CloudSyncService.ACTION_START);
                svc.putExtra(CloudSyncService.EXTRA_THREADS, CloudSyncService.configuredThreads);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc); else startService(svc);
            }
            handler.postDelayed(this::renderUi, 250);
        });
        syncCard.addView(btnToggleSync);
        body.addView(syncCard);

        LinearLayout card = makeCard();
        card.addView(makeHeading(tr("Google Drive Vault", "Kho lưu trữ Google Drive")));
        TextView tvQuota = makeMutedText(cachedQuota != null
            ? String.format(Locale.US, "Drive: %.1f / %.1f GB (%.1f%%)", cachedQuota.usageBytes / 1e9, cachedQuota.limitBytes / 1e9, cachedQuota.usagePercent)
            : tr("Tap Refresh to load recordings.", "Bấm Làm mới để tải danh sách video."));
        card.addView(tvQuota);

        Button btnLoad = makeFullBtn(tr("Refresh Drive Vault", "Làm mới Kho Drive"), true);
        card.addView(btnLoad);

        VideoView player = new VideoView(this);
        player.setVisibility(View.GONE);
        player.setBackgroundColor(Color.parseColor("#090D16"));
        player.setMediaController(new MediaController(this));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(200));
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
                Button rb = makePillBtn(String.format(Locale.US, "▶ %s (%.1f MB)", f.name, f.sizeBytes / (1024.0 * 1024.0)), false);
                rb.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.setMargins(0, dp(5), 0, 0);
                rb.setLayoutParams(rlp);
                rb.setOnClickListener(v -> {
                    String url = streamProxy.buildStreamUrl(f.id);
                    if (!url.isEmpty()) { player.setVisibility(View.VISIBLE); player.setVideoURI(Uri.parse(url)); player.start(); }
                });
                listBox.addView(rb);
            }
        };
        if (!cachedDriveFiles.isEmpty()) renderRows.run();

        btnLoad.setOnClickListener(v -> {
            tvQuota.setText(tr("Loading...", "Đang tải..."));
            new Thread(() -> {
                String tok = CloudApiClient.fetchDriveAccessToken(store.getDriveClientId(), store.getDriveClientSecret(), store.getDriveRefreshToken());
                if (tok.isEmpty()) {
                    handler.post(() -> tvQuota.setText(tr("Connect Google Drive or PC Host in Settings first.", "Hãy kết nối PC Host hoặc Google Drive ở tab Cài đặt trước.")));
                    return;
                }
                streamProxy.setAccessToken(tok);
                cachedQuota = CloudApiClient.fetchDriveQuota(tok);
                cachedDriveFiles = CloudApiClient.listDriveMp4s(tok);
                handler.post(() -> {
                    tvQuota.setText(String.format(Locale.US, "Drive: %.1f / %.1f GB (%.1f%%)", cachedQuota.usageBytes / 1e9, cachedQuota.limitBytes / 1e9, cachedQuota.usagePercent));
                    renderRows.run();
                });
            }).start();
        });
        body.addView(card);
    }

    private void renderSettingsTab(LinearLayout body) {
        // Card 1: 1-Tap Pair with PC Host
        LinearLayout pairCard = makeCard();
        pairCard.addView(makeHeading(tr("1. Connect to PC Host (1-Tap)", "1. Ghép đôi Máy tính (1 chạm)")));
        EditText etPair = makeCleanInput(tr("Paste Pair JSON from PC → Mobile tab", "Dán mã JSON từ PC → mục Điện thoại"), "", false);
        TextView tvPair = makeMutedText(store.getPcHostUrl().isEmpty() ? "" : (tr("Connected: ", "Đã ghép: ") + store.getPcHostUrl()));
        Button btnPair = makeFullBtn(tr("Pair & Import Cameras", "Ghép đôi & Nhập Camera"), true);
        btnPair.setOnClickListener(v -> {
            HostV1Client.PairPayload p = HostV1Client.parsePairPayload(etPair.getText().toString());
            if (p == null) {
                tvPair.setText(tr("Paste the JSON code copied from your PC app.", "Hãy dán mã JSON sao chép từ phần mềm PC."));
                return;
            }
            tvPair.setText(tr("Connecting...", "Đang kết nối..."));
            new Thread(() -> {
                CloudApiClient.SimpleResult res = CloudApiClient.testPcHostConnection(p.url, p.token);
                int added = 0;
                if (res.ok) {
                    store.savePcHost(p.url, p.token);
                    if (!p.workspace.isEmpty()) store.setWorkspaceName(p.workspace);
                    added = importCamerasFromItems(res.items);
                    store.markSetupCompleted(true);
                }
                final int c = added;
                handler.post(() -> {
                    tvPair.setText(res.message + (c > 0 ? " (+" + c + ")" : ""));
                    tvPair.setTextColor(res.ok ? Color.parseColor("#16A34A") : Color.parseColor("#DC2626"));
                });
            }).start();
        });
        pairCard.addView(etPair);
        pairCard.addView(btnPair);
        pairCard.addView(tvPair);
        body.addView(pairCard);

        // Card 2: Personalize (Name + Color Swatches)
        LinearLayout pCard = makeCard();
        pCard.addView(makeHeading(tr("2. Personalize", "2. Cá nhân hóa")));
        EditText etWs = makeCleanInput(tr("App Name", "Tên ứng dụng"), store.getWorkspaceName(), false);
        pCard.addView(etWs);
        LinearLayout swRow = new LinearLayout(this);
        swRow.setOrientation(LinearLayout.HORIZONTAL);
        swRow.setPadding(0, dp(8), 0, dp(8));
        String[] hexes = new String[]{"#EA580C", "#2563EB", "#059669", "#334155"};
        for (String h : hexes) {
            View dot = new View(this);
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(Color.parseColor(h));
            if (h.equalsIgnoreCase(store.getAccentHex())) gd.setStroke(dp(3), Color.parseColor("#0F172A"));
            dot.setBackground(gd);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(34), dp(34));
            dlp.setMargins(0, 0, dp(12), 0);
            dot.setLayoutParams(dlp);
            dot.setOnClickListener(v -> {
                String n = etWs.getText().toString().trim();
                if (!n.isEmpty()) store.setWorkspaceName(n);
                store.setAccentHex(h);
                renderUi();
            });
            swRow.addView(dot);
        }
        pCard.addView(swRow);
        body.addView(pCard);

        // Card 3: Optional Standalone Drive (rclone.conf paste)
        LinearLayout dCard = makeCard();
        dCard.addView(makeHeading(tr("3. Standalone Google Drive (Optional)", "3. Google Drive độc lập (Tùy chọn)")));
        EditText etRc = makeCleanInput(tr("Paste rclone.conf snippet", "Dán đoạn cấu hình rclone.conf"), "", false);
        TextView tvDrv = makeMutedText("");
        Button btnSaveRc = makeFullBtn(tr("Save & Verify Drive", "Lưu & Xác minh Drive"), false);
        btnSaveRc.setOnClickListener(v -> {
            String[] parsed = CloudApiClient.parseRcloneConf(etRc.getText().toString());
            if (parsed[2].isEmpty()) { tvDrv.setText(tr("No refresh_token found.", "Không tìm thấy refresh_token.")); return; }
            tvDrv.setText(tr("Verifying...", "Đang xác minh..."));
            new Thread(() -> {
                CloudApiClient.SimpleResult dr = CloudApiClient.testDriveRefreshToken(parsed[0], parsed[1], parsed[2]);
                if (dr.ok) store.saveDrive(parsed[0], parsed[1], parsed[2], store.getDriveFolderName());
                handler.post(() -> {
                    tvDrv.setText(dr.message);
                    tvDrv.setTextColor(dr.ok ? Color.parseColor("#16A34A") : Color.parseColor("#DC2626"));
                });
            }).start();
        });
        dCard.addView(etRc);
        dCard.addView(btnSaveRc);
        dCard.addView(tvDrv);
        body.addView(dCard);
    }

    private LinearLayout makeCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(Color.WHITE);
        bg.setStroke(dp(1), Color.parseColor("#E2E8F0"));
        c.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(12));
        c.setLayoutParams(lp);
        return c;
    }

    private TextView makeHeading(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#0F172A"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, 0, 0, dp(6));
        return tv;
    }

    private TextView makeMutedText(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#64748B"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setPadding(0, dp(4), 0, dp(6));
        return tv;
    }

    private EditText makeCleanInput(String hint, String value, boolean secret) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(value);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(Color.parseColor("#F1F5F9"));
        et.setBackground(bg);
        et.setInputType(secret ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD) : InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(4));
        et.setLayoutParams(lp);
        return et;
    }

    private Button makeFullBtn(String label, boolean primary) {
        Button b = makePillBtn(label, primary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lp.setMargins(0, dp(8), 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private Button makePillBtn(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(14), dp(6), dp(14), dp(6));
        b.setTextColor(primary ? Color.WHITE : Color.parseColor("#0F172A"));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(primary ? accentColor() : Color.parseColor("#EEF2F7"));
        b.setBackground(bg);
        return b;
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
                JSONObject obj = raw.trim().startsWith("{") ? new JSONObject(raw) : new JSONObject().put("name", raw.trim()).put("brand", "Imou").put("url", "");
                String url = obj.optString("url", "");
                String name = obj.optString("name", "");
                boolean dup = false;
                for (int i = 0; i < existing.length(); i++) {
                    JSONObject e = existing.optJSONObject(i);
                    if (e != null && ((!url.isEmpty() && url.equals(e.optString("url", ""))) || (!name.isEmpty() && name.equals(e.optString("name", ""))))) {
                        dup = true; break;
                    }
                }
                if (!dup) { existing.put(obj); added++; }
            }
            store.setSavedCamerasJson(existing.toString());
        } catch (Throwable ignored) {}
        return added;
    }
}
