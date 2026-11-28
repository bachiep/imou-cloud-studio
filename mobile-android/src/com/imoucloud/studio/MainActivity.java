package com.imoucloud.studio;

import android.app.Activity;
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

import java.util.List;
import java.util.Locale;

/**
 * Public International Android Edition of Imou Cloud Studio v1.1.0 (Bilingual EN / VI).
 * Zero hardcoded personal credentials — includes 3 clean tabs:
 * 1. Setup (Imou OpenAPI, PC Host Pair, Google Drive, Telegram, Hardware Threads)
 * 2. Drive Vault (Quota >=80% Cleanup Advisor + Fast CDN Read-Ahead Video Player)
 * 3. Smart LAN Scan (1-tap ONVIF/Imou camera discovery on local Wi-Fi)
 * Signed by pachipdz (MIT License).
 */
public final class MainActivity extends Activity {
    private SetupStore store;
    private DriveStreamProxy streamProxy;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean isVi;
    private int activeTab = 0; // 0=Setup, 1=Drive Vault, 2=LAN Scan

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new SetupStore(this);
        streamProxy = new DriveStreamProxy();
        String savedLang = store.getLang();
        if ("vi".equals(savedLang)) isVi = true;
        else if ("en".equals(savedLang)) isVi = false;
        else isVi = Locale.getDefault().getLanguage().toLowerCase(Locale.US).startsWith("vi");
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

    private void renderUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#F8FAFC"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(18), dp(14), dp(32));

        // Top Bar
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Imou Cloud Studio");
        title.setTextColor(Color.parseColor("#0F172A"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnLang = makeSmallBtn(isVi ? "VI → EN" : "EN → VI", false);
        btnLang.setOnClickListener(v -> {
            isVi = !isVi;
            store.setLang(isVi ? "vi" : "en");
            renderUi();
        });
        top.addView(btnLang);
        root.addView(top);

        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        TextView sub = new TextView(this);
        sub.setText(tr(
            "v1.1.0 · " + cores + " CPU threads · Local-first · Signed by pachipdz (MIT)",
            "v1.1.0 · " + cores + " luồng CPU · Bảo mật cục bộ · Signed by pachipdz (MIT)"
        ));
        sub.setTextColor(Color.parseColor("#64748B"));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        sub.setPadding(0, dp(3), 0, dp(10));
        root.addView(sub);

        // Unified Segmented Navigation Bar
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setPadding(dp(3), dp(3), dp(3), dp(3));
        GradientDrawable navBg = new GradientDrawable();
        navBg.setCornerRadius(dp(12));
        navBg.setColor(Color.parseColor("#E2E8F0"));
        nav.setBackground(navBg);
        String[] tabNames = new String[]{
            tr("Setup", "Thiết lập"),
            tr("Drive Vault", "Kho Drive"),
            tr("Smart Scan", "Quét LAN")
        };
        for (int i = 0; i < tabNames.length; i++) {
            final int idx = i;
            Button tb = makeSmallBtn(tabNames[i], activeTab == idx);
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

        if (activeTab == 0) {
            renderSetupTab(root);
        } else if (activeTab == 1) {
            renderDriveVaultTab(root);
        } else {
            renderSmartScanTab(root);
        }

        scroll.addView(root);
        setContentView(scroll);
    }

    private void renderSetupTab(LinearLayout root) {
        // Card 1: Imou OpenAPI
        LinearLayout imouCard = makeCard();
        imouCard.addView(makeHeading(tr("1. Imou Cameras (Unlimited)", "1. Camera Imou (Không giới hạn)")));
        Spinner spRegion = new Spinner(this);
        spRegion.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
            new String[]{"sg (Asia-Pacific)", "or (Americas)", "fk (Europe)"}));
        imouCard.addView(spRegion);
        EditText etAppId = makeInput("Imou OpenAPI AppId (open.imoulife.com)", store.getImouAppId(), false);
        EditText etAppSec = makeInput("Imou OpenAPI AppSecret", store.getImouAppSecret(), true);
        imouCard.addView(etAppId);
        imouCard.addView(etAppSec);
        TextView tvImou = makeStatus();
        Button btnImou = makeBtn(tr("Connect & Discover Cameras", "Kết nối & Quét Camera"), true);
        btnImou.setOnClickListener(v -> {
            String reg = spRegion.getSelectedItemPosition() == 1 ? "or" : (spRegion.getSelectedItemPosition() == 2 ? "fk" : "sg");
            String aid = etAppId.getText().toString().trim();
            String asec = etAppSec.getText().toString().trim();
            tvImou.setText(tr("Connecting...", "Đang kết nối..."));
            new Thread(() -> {
                CloudApiClient.SimpleResult res = CloudApiClient.connectImouOpenApi(reg, aid, asec);
                if (res.ok) store.saveImou("openapi", reg, "", aid, asec);
                handler.post(() -> {
                    tvImou.setText(res.message);
                    tvImou.setTextColor(res.ok ? Color.parseColor("#16A34A") : Color.parseColor("#DC2626"));
                });
            }).start();
        });
        imouCard.addView(btnImou);
        imouCard.addView(tvImou);
        root.addView(imouCard);

        // Card 2: PC Host Pair
        LinearLayout pcCard = makeCard();
        pcCard.addView(makeHeading(tr("2. Pair with PC Rust Host (Optional)", "2. Ghép Máy chủ PC Rust (Tùy chọn)")));
        EditText etPcUrl = makeInput("http://192.168.1.100:18088", store.getPcHostUrl(), false);
        EditText etPcTok = makeInput("X-Imou-Token", store.getPcHostToken(), true);
        pcCard.addView(etPcUrl);
        pcCard.addView(etPcTok);
        TextView tvPc = makeStatus();
        Button btnPc = makeBtn(tr("Test & Pair PC Host", "Kiểm tra & Ghép PC"), false);
        btnPc.setOnClickListener(v -> {
            String u = etPcUrl.getText().toString().trim();
            String t = etPcTok.getText().toString().trim();
            tvPc.setText(tr("Testing...", "Đang kiểm tra..."));
            new Thread(() -> {
                CloudApiClient.SimpleResult res = CloudApiClient.testPcHostConnection(u, t);
                if (res.ok) store.savePcHost(u, t);
                handler.post(() -> {
                    tvPc.setText(res.message);
                    tvPc.setTextColor(res.ok ? Color.parseColor("#16A34A") : Color.parseColor("#DC2626"));
                });
            }).start();
        });
        pcCard.addView(btnPc);
        pcCard.addView(tvPc);
        root.addView(pcCard);

        // Card 3: Google Drive
        LinearLayout drvCard = makeCard();
        drvCard.addView(makeHeading(tr("3. Google Drive Vault", "3. Kho Lưu Trữ Google Drive")));
        EditText etCid = makeInput("Google OAuth Client ID", store.getDriveClientId(), false);
        EditText etSec = makeInput("Google OAuth Client Secret", store.getDriveClientSecret(), true);
        EditText etRt = makeInput("OAuth Refresh Token", store.getDriveRefreshToken(), true);
        EditText etFld = makeInput(tr("Folder Name", "Tên thư mục Drive"), store.getDriveFolderName(), false);
        drvCard.addView(etCid);
        drvCard.addView(etSec);
        drvCard.addView(etRt);
        drvCard.addView(etFld);
        TextView tvDrv = makeStatus();
        Button btnDrv = makeBtn(tr("Verify & Save Google Drive", "Xác minh & Lưu Google Drive"), true);
        btnDrv.setOnClickListener(v -> {
            String cid = etCid.getText().toString().trim();
            String csec = etSec.getText().toString().trim();
            String rt = etRt.getText().toString().trim();
            String fl = etFld.getText().toString().trim();
            tvDrv.setText(tr("Verifying...", "Đang xác minh..."));
            new Thread(() -> {
                CloudApiClient.SimpleResult res = CloudApiClient.testDriveRefreshToken(cid, csec, rt);
                if (res.ok) store.saveDrive(cid, csec, rt, fl.isEmpty() ? "ImouCloudStudio" : fl);
                handler.post(() -> {
                    tvDrv.setText(res.message);
                    tvDrv.setTextColor(res.ok ? Color.parseColor("#16A34A") : Color.parseColor("#DC2626"));
                });
            }).start();
        });
        drvCard.addView(btnDrv);
        drvCard.addView(tvDrv);
        root.addView(drvCard);

        // Card 4: Telegram
        LinearLayout tgCard = makeCard();
        tgCard.addView(makeHeading(tr("4. Telegram Bot (Optional)", "4. Bot Telegram (Tùy chọn)")));
        EditText etTgTok = makeInput("Bot Token", store.getTgBotToken(), true);
        EditText etTgChat = makeInput("Chat ID", store.getTgChatId(), false);
        EditText etTgTopic = makeInput(tr("Topic ID (optional)", "Topic ID (tùy chọn)"), store.getTgTopicId(), false);
        tgCard.addView(etTgTok);
        tgCard.addView(etTgChat);
        tgCard.addView(etTgTopic);
        TextView tvTg = makeStatus();
        Button btnTg = makeBtn(tr("Save & Send Test Message", "Lưu & Gửi tin thử"), false);
        btnTg.setOnClickListener(v -> {
            String tok = etTgTok.getText().toString().trim();
            String cid = etTgChat.getText().toString().trim();
            String tid = etTgTopic.getText().toString().trim();
            tvTg.setText(tr("Sending...", "Đang gửi..."));
            new Thread(() -> {
                CloudApiClient.SimpleResult res = CloudApiClient.testTelegramBot(tok, cid, tid, isVi);
                if (res.ok) store.saveTelegram(tok, cid, tid);
                handler.post(() -> {
                    tvTg.setText(res.message);
                    tvTg.setTextColor(res.ok ? Color.parseColor("#16A34A") : Color.parseColor("#DC2626"));
                });
            }).start();
        });
        tgCard.addView(btnTg);
        tgCard.addView(tvTg);
        root.addView(tgCard);
    }

    private void renderDriveVaultTab(LinearLayout root) {
        LinearLayout card = makeCard();
        card.addView(makeHeading(tr("Google Drive Vault & >=80% Cleanup", "Kho Drive & Cảnh báo dọn dẹp >=80%")));

        TextView tvQuota = makeStatus();
        tvQuota.setText(tr("Tap Refresh to load Drive quota & recordings.", "Chạm Làm mới để tải dung lượng & danh sách video."));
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
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220));
        plp.setMargins(0, dp(10), 0, dp(6));
        card.addView(player, plp);

        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(8), 0, 0);
        card.addView(listBox);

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
                handler.post(() -> {
                    double usedGb = q.usageBytes / (1024.0 * 1024.0 * 1024.0);
                    double limGb = q.limitBytes / (1024.0 * 1024.0 * 1024.0);
                    String qText = String.format(Locale.US, "Drive: %.1f / %.1f GB (%.1f%%)%s",
                        usedGb, limGb, q.usagePercent,
                        q.needsCleanup ? tr(" · WARNING >=80% CLEANUP RECOMMENDED!", " · CẢNH BÁO >=80%: NÊN DỌN DẸP!") : "");
                    tvQuota.setText(qText);
                    tvQuota.setTextColor(q.needsCleanup ? Color.parseColor("#DC2626") : Color.parseColor("#0F172A"));

                    listBox.removeAllViews();
                    for (CloudApiClient.DriveFileRow f : files) {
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
                });
            }).start();
        });

        btnClean.setOnClickListener(v -> {
            String ymd = etCleanDate.getText().toString().trim();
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
        });

        root.addView(card);
    }

    private void renderSmartScanTab(LinearLayout root) {
        LinearLayout card = makeCard();
        card.addView(makeHeading(tr("Smart LAN Camera Discovery (ONVIF / Imou)", "Quét Camera LAN Thông Minh (ONVIF / Imou)")));
        TextView tvScan = makeStatus();
        tvScan.setText(tr("Scans your local Wi-Fi for Imou/Dahua/ONVIF cameras automatically.", "Tự động quét mạng Wi-Fi nội bộ tìm camera Imou/Dahua/ONVIF."));
        card.addView(tvScan);

        LinearLayout resultsBox = new LinearLayout(this);
        resultsBox.setOrientation(LinearLayout.VERTICAL);
        Button btnScan = makeBtn(tr("Start Smart LAN Scan", "Bắt đầu Quét LAN"), true);
        btnScan.setOnClickListener(v -> {
            tvScan.setText(tr("Scanning UDP 239.255.255.250:3702...", "Đang quét UDP 239.255.255.250:3702..."));
            resultsBox.removeAllViews();
            new Thread(() -> {
                List<String> cams = CloudApiClient.discoverLanCamerasOnvif();
                handler.post(() -> {
                    if (cams.isEmpty()) {
                        tvScan.setText(tr("No ONVIF cameras responded on LAN.", "Không thấy camera ONVIF phản hồi trong LAN."));
                    } else {
                        tvScan.setText(tr("Discovered " + cams.size() + " camera(s):", "Tìm thấy " + cams.size() + " camera:"));
                        for (String c : cams) {
                            TextView item = new TextView(this);
                            item.setText("• " + c);
                            item.setTextColor(Color.parseColor("#0F172A"));
                            item.setPadding(0, dp(4), 0, dp(4));
                            resultsBox.addView(item);
                        }
                    }
                });
            }).start();
        });
        card.addView(btnScan);
        card.addView(resultsBox);
        root.addView(card);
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
        bg.setColor(primary ? Color.parseColor("#EA580C") : Color.parseColor("#F1F5F9"));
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
}
