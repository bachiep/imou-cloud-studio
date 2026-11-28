package com.imoucloud.studio;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * Public International Android Edition of Imou Cloud Studio (Bilingual EN / VI).
 * Zero hardcoded personal credentials — guides every user through Imou, Google Drive,
 * PC Host pairing, and optional Telegram setup on first launch.
 * Signed by pachipdz (MIT License).
 */
public final class MainActivity extends Activity {
    private SetupStore store;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean isVi;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new SetupStore(this);
        String savedLang = store.getLang();
        if ("vi".equals(savedLang)) isVi = true;
        else if ("en".equals(savedLang)) isVi = false;
        else isVi = Locale.getDefault().getLanguage().toLowerCase(Locale.US).startsWith("vi");

        renderUi();
    }

    private String tr(String en, String vi) {
        return isVi ? vi : en;
    }

    private void renderUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#F8FAFC"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(32));

        // Header + Language Toggle
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("Imou Cloud Studio");
        title.setTextColor(Color.parseColor("#0F172A"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnLang = makeBtn(isVi ? "VI → EN" : "EN → VI", false);
        btnLang.setOnClickListener(v -> {
            isVi = !isVi;
            store.setLang(isVi ? "vi" : "en");
            renderUi();
        });
        top.addView(btnLang);
        root.addView(top);

        TextView sub = new TextView(this);
        sub.setText(tr(
            "International Edition · Local-first privacy · Signed by pachipdz (MIT)",
            "Bản Quốc Tế · Bảo mật cục bộ 100% · Signed by pachipdz (MIT)"
        ));
        sub.setTextColor(Color.parseColor("#64748B"));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        sub.setPadding(0, dp(4), 0, dp(14));
        root.addView(sub);

        // Card 1: Imou OpenAPI / Account Setup
        LinearLayout imouCard = makeCard();
        imouCard.addView(makeHeading(tr("1. Imou Camera Connection", "1. Kết nối Camera Imou")));

        Spinner spRegion = new Spinner(this);
        String[] regions = new String[]{"sg (Asia-Pacific)", "or (Americas)", "fk (Europe)"};
        spRegion.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, regions));
        imouCard.addView(spRegion);

        EditText etAppId = makeInput(tr("Imou OpenAPI AppId (open.imoulife.com)", "Mã AppId Imou OpenAPI (open.imoulife.com)"), store.getImouAppId(), false);
        EditText etAppSecret = makeInput(tr("Imou OpenAPI AppSecret", "Mã AppSecret Imou OpenAPI"), store.getImouAppSecret(), true);
        imouCard.addView(etAppId);
        imouCard.addView(etAppSecret);

        TextView tvImouStatus = makeStatus();
        Button btnConnectImou = makeBtn(tr("Connect & Discover Cameras", "Kết nối & Quét Camera"), true);
        btnConnectImou.setOnClickListener(v -> {
            String region = spRegion.getSelectedItemPosition() == 1 ? "or" : (spRegion.getSelectedItemPosition() == 2 ? "fk" : "sg");
            String appId = etAppId.getText().toString().trim();
            String appSec = etAppSecret.getText().toString().trim();
            tvImouStatus.setText(tr("Connecting...", "Đang kết nối..."));
            new Thread(() -> {
                CloudApiClient.SimpleResult res = CloudApiClient.connectImouOpenApi(region, appId, appSec);
                if (res.ok) store.saveImou("openapi", region, "", appId, appSec);
                handler.post(() -> {
                    tvImouStatus.setText(res.message);
                    tvImouStatus.setTextColor(res.ok ? Color.parseColor("#16A34A") : Color.parseColor("#DC2626"));
                });
            }).start();
        });
        imouCard.addView(btnConnectImou);
        imouCard.addView(tvImouStatus);
        root.addView(imouCard);

        // Card 2: Pair with PC Rust Host (Optional)
        LinearLayout pcCard = makeCard();
        pcCard.addView(makeHeading(tr("2. Pair with PC Rust Host (Optional)", "2. Ghép nối Máy chủ PC Rust (Tùy chọn)")));
        EditText etPcUrl = makeInput("http://192.168.1.100:18088", store.getPcHostUrl(), false);
        EditText etPcTok = makeInput("X-Imou-Token", store.getPcHostToken(), true);
        pcCard.addView(etPcUrl);
        pcCard.addView(etPcTok);
        TextView tvPcStatus = makeStatus();
        Button btnPairPc = makeBtn(tr("Test & Pair PC Host", "Kiểm tra & Ghép máy chủ PC"), false);
        btnPairPc.setOnClickListener(v -> {
            String u = etPcUrl.getText().toString().trim();
            String t = etPcTok.getText().toString().trim();
            tvPcStatus.setText(tr("Checking PC Host...", "Đang kiểm tra máy chủ PC..."));
            new Thread(() -> {
                CloudApiClient.SimpleResult res = CloudApiClient.testPcHostConnection(u, t);
                if (res.ok) store.savePcHost(u, t);
                handler.post(() -> {
                    tvPcStatus.setText(res.message);
                    tvPcStatus.setTextColor(res.ok ? Color.parseColor("#16A34A") : Color.parseColor("#DC2626"));
                });
            }).start();
        });
        pcCard.addView(btnPairPc);
        pcCard.addView(tvPcStatus);
        root.addView(pcCard);

        // Card 3: Google Drive Setup
        LinearLayout drvCard = makeCard();
        drvCard.addView(makeHeading(tr("3. Google Drive Vault", "3. Kho Lưu Trữ Google Drive")));
        EditText etDrvCid = makeInput("Google OAuth Client ID", store.getDriveClientId(), false);
        EditText etDrvSec = makeInput("Google OAuth Client Secret", store.getDriveClientSecret(), true);
        EditText etDrvRt = makeInput("OAuth Refresh Token", store.getDriveRefreshToken(), true);
        EditText etDrvFolder = makeInput(tr("Folder Name", "Tên thư mục Drive"), store.getDriveFolderName(), false);
        drvCard.addView(etDrvCid);
        drvCard.addView(etDrvSec);
        drvCard.addView(etDrvRt);
        drvCard.addView(etDrvFolder);
        TextView tvDrvStatus = makeStatus();
        Button btnTestDrv = makeBtn(tr("Verify & Save Google Drive", "Xác minh & Lưu Google Drive"), true);
        btnTestDrv.setOnClickListener(v -> {
            String cid = etDrvCid.getText().toString().trim();
            String csec = etDrvSec.getText().toString().trim();
            String rt = etDrvRt.getText().toString().trim();
            String folder = etDrvFolder.getText().toString().trim();
            tvDrvStatus.setText(tr("Verifying OAuth token...", "Đang xác minh OAuth..."));
            new Thread(() -> {
                CloudApiClient.SimpleResult res = CloudApiClient.testDriveRefreshToken(cid, csec, rt);
                if (res.ok) store.saveDrive(cid, csec, rt, folder.isEmpty() ? "ImouCloudStudio" : folder);
                handler.post(() -> {
                    tvDrvStatus.setText(res.message);
                    tvDrvStatus.setTextColor(res.ok ? Color.parseColor("#16A34A") : Color.parseColor("#DC2626"));
                });
            }).start();
        });
        drvCard.addView(btnTestDrv);
        drvCard.addView(tvDrvStatus);
        root.addView(drvCard);

        // Card 4: Telegram Bot Setup
        LinearLayout tgCard = makeCard();
        tgCard.addView(makeHeading(tr("4. Telegram Bot Alerts (Optional)", "4. Bot Cảnh Báo Telegram (Tùy chọn)")));
        EditText etTgTok = makeInput("Bot Token (123456:ABC...)", store.getTgBotToken(), true);
        EditText etTgChat = makeInput("Chat ID", store.getTgChatId(), false);
        EditText etTgTopic = makeInput(tr("Topic ID (optional)", "Topic ID (tùy chọn)"), store.getTgTopicId(), false);
        tgCard.addView(etTgTok);
        tgCard.addView(etTgChat);
        tgCard.addView(etTgTopic);
        TextView tvTgStatus = makeStatus();
        Button btnTestTg = makeBtn(tr("Save & Send Test Message", "Lưu & Gửi tin nhắn thử"), false);
        btnTestTg.setOnClickListener(v -> {
            String tok = etTgTok.getText().toString().trim();
            String cid = etTgChat.getText().toString().trim();
            String tid = etTgTopic.getText().toString().trim();
            tvTgStatus.setText(tr("Sending...", "Đang gửi..."));
            new Thread(() -> {
                CloudApiClient.SimpleResult res = CloudApiClient.testTelegramBot(tok, cid, tid, isVi);
                if (res.ok) store.saveTelegram(tok, cid, tid);
                handler.post(() -> {
                    tvTgStatus.setText(res.message);
                    tvTgStatus.setTextColor(res.ok ? Color.parseColor("#16A34A") : Color.parseColor("#DC2626"));
                });
            }).start();
        });
        tgCard.addView(btnTestTg);
        tgCard.addView(tvTgStatus);
        root.addView(tgCard);

        Button btnFinish = makeBtn(tr("Complete Setup", "Hoàn tất thiết lập"), true);
        btnFinish.setOnClickListener(v -> {
            store.markSetupCompleted(true);
            Toast.makeText(this, tr("Setup saved locally!", "Đã lưu cấu hình cục bộ!"), Toast.LENGTH_SHORT).show();
        });
        root.addView(btnFinish);

        scroll.addView(root);
        setContentView(scroll);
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
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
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
        tv.setPadding(0, 0, 0, dp(8));
        return tv;
    }

    private EditText makeInput(String hint, String value, boolean secret) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(value);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        et.setInputType(secret
            ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD)
            : InputType.TYPE_CLASS_TEXT);
        return et;
    }

    private Button makeBtn(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(primary ? Color.WHITE : Color.parseColor("#0F172A"));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(primary ? Color.parseColor("#EA580C") : Color.parseColor("#F1F5F9"));
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(42)
        );
        lp.setMargins(0, dp(8), 0, 0);
        b.setLayoutParams(lp);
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
