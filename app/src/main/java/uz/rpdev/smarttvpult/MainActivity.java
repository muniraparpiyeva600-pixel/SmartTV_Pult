package uz.rpdev.smarttvpult;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import android.content.Intent;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class MainActivity extends Activity {

    private static final String PREFS = "smarttv_pult_prefs";
    private static final String KEY_URL = "saved_tv_url";
    private static final String KEY_MAC = "saved_pc_mac";
    private static final String KEY_TUNNEL = "saved_tunnel_url";
    private static final String KEY_CODE = "saved_pair_code";
    private static final String KEY_QR = "saved_qr_payload";
    private static final int TARGET_FPS = 10;
    private static final int DEFAULT_PORT = 17865;

    private SharedPreferences prefs;
    private Handler ui;

    private FrameLayout root;
    private ScrollView connectView;
    private LinearLayout webContainer;
    private LinearLayout errorOverlay;
    private TextView errorText;
    private WebView webView;
    private EditText urlInput;
    private EditText macInput;
    private EditText tunnelInput;
    private EditText codeInput;
    private EditText qrInput;
    private TextView scanStatus;
    private Button scanBtn;

    private boolean inWebMode = false;
    private boolean isFullscreenMode = false;
    private LinearLayout topBar;
    private Button fsBtn;
    private String currentUrl = "";
    private long lastBackPressMs = 0L;
    private boolean scanning = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        ui = new Handler(Looper.getMainLooper());

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#060c1a"));

        buildConnectView();
        buildWebView();

        root.addView(connectView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(webContainer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(errorOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);

        String savedMac = prefs.getString(KEY_MAC, "").trim();
        String savedTunnel = prefs.getString(KEY_TUNNEL, "").trim();
        String savedCode = prefs.getString(KEY_CODE, "").trim();
        String savedQr = prefs.getString(KEY_QR, "").trim();
        if (!savedTunnel.isEmpty() && tunnelInput != null) tunnelInput.setText(savedTunnel);
        if (!savedCode.isEmpty() && codeInput != null) codeInput.setText(savedCode);
        if (!savedQr.isEmpty() && qrInput != null) qrInput.setText(savedQr);
        if (!savedMac.isEmpty() && macInput != null) {
            macInput.setText(savedMac);
        }
        String saved = prefs.getString(KEY_URL, "").trim();
        if (!saved.isEmpty()) {
            urlInput.setText(saved);
            openTvUrl(saved, false);
        } else {
            showConnectScreen();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && isFullscreenMode) {
            applyImmersiveFullscreen(true);
        }
    }

    private void applyImmersiveFullscreen(boolean enabled) {
        isFullscreenMode = enabled;
        View decor = getWindow().getDecorView();
        if (enabled) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                int flags = View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
                decor.setSystemUiVisibility(flags);
            }
            if (topBar != null) {
                topBar.setVisibility(View.GONE);
            }
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            }
            if (topBar != null) {
                topBar.setVisibility(View.VISIBLE);
            }
        }
        if (webView != null && inWebMode) {
            String js = "window.smartTvSetFullscreen && window.smartTvSetFullscreen(" + (enabled ? "true" : "false") + ");";
            webView.evaluateJavascript(js, null);
        }
    }

    private void toggleFullscreenMode() {
        applyImmersiveFullscreen(!isFullscreenMode);
        Toast.makeText(
                this,
                isFullscreenMode ? "To'liq ekran yoqildi (Orqaga = chiqish)" : "Oddiy rejim",
                Toast.LENGTH_SHORT
        ).show();
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private GradientDrawable rounded(int fillColor, int strokeColor, float strokeDp, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) {
            d.setStroke(dp(strokeDp), strokeColor);
        }
        return d;
    }

    private void buildConnectView() {
        connectView = new ScrollView(this);
        connectView.setFillViewport(true);
        connectView.setBackgroundColor(Color.parseColor("#060c1a"));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(22), dp(42), dp(22), dp(28));

        TextView badge = new TextView(this);
        badge.setText("TV");
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(26);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(rounded(Color.parseColor("#0ea5e9"), Color.parseColor("#38bdf8"), 2, 20));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(74), dp(74));
        bLp.bottomMargin = dp(16);
        col.addView(badge, bLp);

        TextView title = new TextView(this);
        title.setText("SmartTV Pult");
        title.setTextColor(Color.parseColor("#f4f7fc"));
        title.setTextSize(24);
        title.setTypeface(null, Typeface.BOLD);
        col.addView(title);

        TextView sub = new TextView(this);
        sub.setText("TV ekrani jonli ko'rinadi va boshqariladi.\nBir xil Wi-Fi tarmog'ida ulang.");
        sub.setTextColor(Color.parseColor("#94a3b8"));
        sub.setTextSize(13);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(8);
        sLp.bottomMargin = dp(24);
        col.addView(sub, sLp);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setBackground(rounded(Color.parseColor("#101a30"), Color.parseColor("#243456"), 1, 18));

        TextView lbl = new TextView(this);
        lbl.setText("TV havolasi (QR koddan nusxa oling):");
        lbl.setTextColor(Color.parseColor("#cbd5e1"));
        lbl.setTextSize(13);
        card.addView(lbl);

        urlInput = new EditText(this);
        urlInput.setHint("http://192.168.1.50:17865/r?t=...");
        urlInput.setHintTextColor(Color.parseColor("#64748b"));
        urlInput.setTextColor(Color.WHITE);
        urlInput.setTextSize(14);
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setPadding(dp(12), dp(12), dp(12), dp(12));
        urlInput.setBackground(rounded(Color.parseColor("#070d1c"), Color.parseColor("#334155"), 1, 12));
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        iLp.topMargin = dp(8);
        iLp.bottomMargin = dp(12);
        card.addView(urlInput, iLp);

        LinearLayout utilRow = new LinearLayout(this);
        utilRow.setOrientation(LinearLayout.HORIZONTAL);

        Button pasteBtn = new Button(this);
        pasteBtn.setText("Buferdan joylash");
        pasteBtn.setTextColor(Color.WHITE);
        pasteBtn.setAllCaps(false);
        pasteBtn.setTextSize(13);
        pasteBtn.setBackground(rounded(Color.parseColor("#1e293b"), Color.parseColor("#475569"), 1, 12));
        pasteBtn.setOnClickListener(v -> pasteClipboard());
        LinearLayout.LayoutParams u1 = new LinearLayout.LayoutParams(0, dp(44), 1f);
        u1.rightMargin = dp(6);
        utilRow.addView(pasteBtn, u1);

        scanBtn = new Button(this);
        scanBtn.setText("Wi-Fi dan topish");
        scanBtn.setTextColor(Color.WHITE);
        scanBtn.setAllCaps(false);
        scanBtn.setTextSize(13);
        scanBtn.setBackground(rounded(Color.parseColor("#1e293b"), Color.parseColor("#475569"), 1, 12));
        scanBtn.setOnClickListener(v -> scanLanForTv());
        LinearLayout.LayoutParams u2 = new LinearLayout.LayoutParams(0, dp(44), 1f);
        u2.leftMargin = dp(6);
        utilRow.addView(scanBtn, u2);
        card.addView(utilRow);

        scanStatus = new TextView(this);
        scanStatus.setText("");
        scanStatus.setTextColor(Color.parseColor("#38bdf8"));
        scanStatus.setTextSize(12);
        scanStatus.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(8);
        card.addView(scanStatus, stLp);

        Button connectBtn = new Button(this);
        connectBtn.setText("Ulanish");
        connectBtn.setTextColor(Color.WHITE);
        connectBtn.setTextSize(16);
        connectBtn.setTypeface(null, Typeface.BOLD);
        connectBtn.setAllCaps(false);
        connectBtn.setBackground(rounded(Color.parseColor("#0284c7"), Color.parseColor("#38bdf8"), 1, 14));
        connectBtn.setOnClickListener(v -> {
            String raw = urlInput.getText().toString().trim();
            if (raw.isEmpty()) {
                Toast.makeText(this, "Avval TV havolasini kiriting", Toast.LENGTH_SHORT).show();
                return;
            }
            if (!raw.startsWith("http://") && !raw.startsWith("https://")) {
                raw = "http://" + raw;
            }
            openTvUrl(raw, true);
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
        cLp.topMargin = dp(12);
        card.addView(connectBtn, cLp);

        col.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout multiCard = new LinearLayout(this);
        multiCard.setOrientation(LinearLayout.VERTICAL);
        multiCard.setPadding(dp(18), dp(16), dp(18), dp(16));
        multiCard.setBackground(rounded(Color.parseColor("#101a30"), Color.parseColor("#243456"), 1, 18));
        LinearLayout.LayoutParams mcLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mcLp.topMargin = dp(14);

        TextView mcTitle = new TextView(this);
        mcTitle.setText("Masofaviy + Wi-Fi ulanish (Kod, Tunnel, QR, LAN • 10 FPS):");
        mcTitle.setTextColor(Color.parseColor("#e2e8f0"));
        mcTitle.setTextSize(13);
        mcTitle.setTypeface(null, Typeface.BOLD);
        multiCard.addView(mcTitle);

        codeInput = new EditText(this);
        codeInput.setHint("6 xonali ulanish kodi (masalan: 482910)");
        codeInput.setHintTextColor(Color.parseColor("#64748b"));
        codeInput.setTextColor(Color.WHITE);
        codeInput.setTextSize(14);
        codeInput.setSingleLine(true);
        codeInput.setPadding(dp(12), dp(11), dp(12), dp(11));
        codeInput.setBackground(rounded(Color.parseColor("#070d1c"), Color.parseColor("#334155"), 1, 12));
        cLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cLp.topMargin = dp(8);
        multiCard.addView(codeInput, cLp);

        tunnelInput = new EditText(this);
        tunnelInput.setHint("Tunnel linki (https://xxxx.trycloudflare.com)");
        tunnelInput.setHintTextColor(Color.parseColor("#64748b"));
        tunnelInput.setTextColor(Color.WHITE);
        tunnelInput.setTextSize(14);
        tunnelInput.setSingleLine(true);
        tunnelInput.setPadding(dp(12), dp(11), dp(12), dp(11));
        tunnelInput.setBackground(rounded(Color.parseColor("#070d1c"), Color.parseColor("#334155"), 1, 12));
        tLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(8);
        multiCard.addView(tunnelInput, tLp);

        qrInput = new EditText(this);
        qrInput.setHint("QR matni yoki JSON/URL (ixtiyoriy)");
        qrInput.setHintTextColor(Color.parseColor("#64748b"));
        qrInput.setTextColor(Color.WHITE);
        qrInput.setTextSize(14);
        qrInput.setSingleLine(true);
        qrInput.setPadding(dp(12), dp(11), dp(12), dp(11));
        qrInput.setBackground(rounded(Color.parseColor("#070d1c"), Color.parseColor("#334155"), 1, 12));
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        qLp.topMargin = dp(8);
        qLp.bottomMargin = dp(10);
        multiCard.addView(qrInput, qLp);

        LinearLayout multiRow = new LinearLayout(this);
        multiRow.setOrientation(LinearLayout.HORIZONTAL);

        Button smartConnectBtn = new Button(this);
        smartConnectBtn.setText("Avto ulanish (10 FPS)");
        smartConnectBtn.setTextColor(Color.WHITE);
        smartConnectBtn.setTextSize(14);
        smartConnectBtn.setTypeface(null, Typeface.BOLD);
        smartConnectBtn.setAllCaps(false);
        smartConnectBtn.setBackground(rounded(Color.parseColor("#2563eb"), Color.parseColor("#60a5fa"), 1, 14));
        smartConnectBtn.setOnClickListener(v -> connectUsingBestMethod());
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        scLp.rightMargin = dp(8);
        multiRow.addView(smartConnectBtn, scLp);

        Button qrScanBtn = new Button(this);
        qrScanBtn.setText("QR / Kamera");
        qrScanBtn.setTextColor(Color.WHITE);
        qrScanBtn.setTextSize(14);
        qrScanBtn.setAllCaps(false);
        qrScanBtn.setBackground(rounded(Color.parseColor("#0f766e"), Color.parseColor("#2dd4bf"), 1, 14));
        qrScanBtn.setOnClickListener(v -> openQrIntentOrParse());
        multiRow.addView(qrScanBtn, new LinearLayout.LayoutParams(0, dp(46), 0.65f));

        multiCard.addView(multiRow);
        col.addView(multiCard, mcLp);

                LinearLayout wolCard = new LinearLayout(this);
        wolCard.setOrientation(LinearLayout.VERTICAL);
        wolCard.setPadding(dp(18), dp(16), dp(18), dp(16));
        wolCard.setBackground(rounded(Color.parseColor("#101a30"), Color.parseColor("#243456"), 1, 18));
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wLp.topMargin = dp(14);

        TextView wLbl = new TextView(this);
        wLbl.setText("Kompyuter MAC manzili (o'chirilganda yoqish — Wake-on-LAN):");
        wLbl.setTextColor(Color.parseColor("#cbd5e1"));
        wLbl.setTextSize(13);
        wolCard.addView(wLbl);

        macInput = new EditText(this);
        macInput.setHint("AA:BB:CC:DD:EE:FF");
        macInput.setHintTextColor(Color.parseColor("#64748b"));
        macInput.setTextColor(Color.WHITE);
        macInput.setTextSize(14);
        macInput.setSingleLine(true);
        macInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        macInput.setPadding(dp(12), dp(12), dp(12), dp(12));
        macInput.setBackground(rounded(Color.parseColor("#070d1c"), Color.parseColor("#334155"), 1, 12));
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mLp.topMargin = dp(8);
        mLp.bottomMargin = dp(10);
        wolCard.addView(macInput, mLp);

        Button wolBtn = new Button(this);
        wolBtn.setText("Kompyuterni yoqish (Wake-on-LAN)");
        wolBtn.setTextColor(Color.WHITE);
        wolBtn.setTextSize(15);
        wolBtn.setTypeface(null, Typeface.BOLD);
        wolBtn.setAllCaps(false);
        wolBtn.setBackground(rounded(Color.parseColor("#16a34a"), Color.parseColor("#4ade80"), 1, 14));
        wolBtn.setOnClickListener(v -> sendWakeOnLan());
        wolCard.addView(wolBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));

        col.addView(wolCard, wLp);

                TextView tip = new TextView(this);
        tip.setText("Maslahat: TV menyusida telefon belgisini bosib QR kod tagidagi havolani bir marta kiriting — keyin ilova o'zi avtomatik ulanadi.\nTelefonning ovoz tugmalari TV ovozini boshqaradi.");
        tip.setTextColor(Color.parseColor("#64748b"));
        tip.setTextSize(12);
        tip.setGravity(Gravity.CENTER);
        tLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(18);
        col.addView(tip, tLp);

        connectView.addView(col);
    }

    private void buildWebView() {
        webContainer = new LinearLayout(this);
        webContainer.setOrientation(LinearLayout.VERTICAL);
        webContainer.setBackgroundColor(Color.parseColor("#060c1a"));

        // Slim native header bar
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#0a1224"));
        topBar.setPadding(dp(12), dp(4), dp(8), dp(4));

        TextView barTitle = new TextView(this);
        barTitle.setText("SmartTV Pult");
        barTitle.setTextColor(Color.parseColor("#e2e8f0"));
        barTitle.setTextSize(13);
        barTitle.setTypeface(null, Typeface.BOLD);
        topBar.addView(barTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        fsBtn = new Button(this);
        fsBtn.setText("Full");
        fsBtn.setAllCaps(false);
        fsBtn.setTextColor(Color.WHITE);
        fsBtn.setTextSize(12);
        fsBtn.setBackground(rounded(Color.parseColor("#0284c7"), 0, 0, 8));
        fsBtn.setOnClickListener(v -> toggleFullscreenMode());
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32));
        fLp.rightMargin = dp(6);
        topBar.addView(fsBtn, fLp);

                Button reloadBtn = new Button(this);
        reloadBtn.setText("↻");
        reloadBtn.setTextColor(Color.WHITE);
        reloadBtn.setTextSize(15);
        reloadBtn.setBackground(rounded(Color.parseColor("#1e293b"), 0, 0, 8));
        reloadBtn.setOnClickListener(v -> {
            errorOverlay.setVisibility(View.GONE);
            if (!currentUrl.isEmpty()) webView.loadUrl(currentUrl);
        });
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(dp(40), dp(32));
        rLp.rightMargin = dp(6);
        topBar.addView(reloadBtn, rLp);

        Button cfgBtn = new Button(this);
        cfgBtn.setText("Manzil");
        cfgBtn.setAllCaps(false);
        cfgBtn.setTextColor(Color.WHITE);
        cfgBtn.setTextSize(12);
        cfgBtn.setBackground(rounded(Color.parseColor("#1e293b"), 0, 0, 8));
        cfgBtn.setOnClickListener(v -> showConnectScreen());
        topBar.addView(cfgBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)));

        webContainer.addView(topBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40)));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#060c1a"));
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setCacheMode(WebSettings.LOAD_NO_CACHE);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }

        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                applyTenFpsClientPacing();
                if (inWebMode && !url.startsWith("about:")) {
                    errorOverlay.setVisibility(View.GONE);
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    if (req != null && req.isForMainFrame()) {
                        showErrorScreen("Kompyuterga ulanib bo'lmadi.\nSmartTV_CtrlT.exe ishlayotganini va bir xil Wi-Fi da ekaningizni tekshiring.");
                    }
                }
            }

            @SuppressWarnings("deprecation")
            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                    showErrorScreen("Kompyuterga ulanib bo'lmadi.\n" + description);
                }
            }
        });

        webContainer.addView(webView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Error overlay
        errorOverlay = new LinearLayout(this);
        errorOverlay.setOrientation(LinearLayout.VERTICAL);
        errorOverlay.setGravity(Gravity.CENTER);
        errorOverlay.setBackgroundColor(Color.parseColor("#EE060c1a"));
        errorOverlay.setPadding(dp(26), dp(26), dp(26), dp(26));
        errorOverlay.setVisibility(View.GONE);

        errorText = new TextView(this);
        errorText.setTextColor(Color.parseColor("#f1f5f9"));
        errorText.setTextSize(15);
        errorText.setGravity(Gravity.CENTER);
        errorOverlay.addView(errorText);

        Button retryBtn = new Button(this);
        retryBtn.setText("Qayta urinish");
        retryBtn.setAllCaps(false);
        retryBtn.setTextColor(Color.WHITE);
        retryBtn.setBackground(rounded(Color.parseColor("#0284c7"), 0, 0, 12));
        retryBtn.setOnClickListener(v -> {
            errorOverlay.setVisibility(View.GONE);
            if (!currentUrl.isEmpty()) webView.loadUrl(currentUrl);
        });
        LinearLayout.LayoutParams rtLp = new LinearLayout.LayoutParams(dp(200), dp(46));
        rtLp.topMargin = dp(18);
        errorOverlay.addView(retryBtn, rtLp);

        Button changeBtn = new Button(this);
        changeBtn.setText("Manzilni o'zgartirish");
        changeBtn.setAllCaps(false);
        changeBtn.setTextColor(Color.WHITE);
        changeBtn.setBackground(rounded(Color.parseColor("#1e293b"), 0, 0, 12));
        changeBtn.setOnClickListener(v -> showConnectScreen());
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(dp(200), dp(44));
        chLp.topMargin = dp(10);
        errorOverlay.addView(changeBtn, chLp);
    }

    private void showConnectScreen() {
        inWebMode = false;
        applyImmersiveFullscreen(false);
        connectView.setVisibility(View.VISIBLE);
        webContainer.setVisibility(View.GONE);
        errorOverlay.setVisibility(View.GONE);
    }

    private void openTvUrl(String url, boolean save) {
        currentUrl = url;
        if (save) {
            prefs.edit().putString(KEY_URL, url).apply();
        }
        inWebMode = true;
        connectView.setVisibility(View.GONE);
        webContainer.setVisibility(View.VISIBLE);
        errorOverlay.setVisibility(View.GONE);
        webView.loadUrl(url);
    }

    private void showErrorScreen(String msg) {
        ui.post(() -> {
            errorText.setText(msg);
            errorOverlay.setVisibility(View.VISIBLE);
        });
    }

    private void pasteClipboard() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData cd = cm.getPrimaryClip();
                if (cd != null && cd.getItemCount() > 0 && cd.getItemAt(0).getText() != null) {
                    String txt = cd.getItemAt(0).getText().toString().trim();
                    urlInput.setText(txt);
                    Toast.makeText(this, "Joylandi", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            Toast.makeText(this, "Bufer bo'sh", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "O'qib bo'lmadi", Toast.LENGTH_SHORT).show();
        }
    }

    private String getLocalIpv4Prefix() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) {
                        String ip = addr.getHostAddress();
                        if (ip != null) {
                            int lastDot = ip.lastIndexOf('.');
                            if (lastDot > 0) return ip.substring(0, lastDot + 1);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void scanLanForTv() {
        if (scanning) return;
        String prefix = getLocalIpv4Prefix();
        if (prefix == null) {
            scanStatus.setText("Wi-Fi tarmoq topilmadi. Wi-Fi ni yoqing.");
            return;
        }
        scanning = true;
        scanBtn.setEnabled(false);
        scanStatus.setText(prefix + "x tarmog'ida TV qidirilmoqda...");

        String existingToken = "";
        try {
            String cur = urlInput.getText().toString().trim();
            if (!cur.isEmpty()) {
                Uri u = Uri.parse(cur.startsWith("http") ? cur : "http://" + cur);
                String t = u.getQueryParameter("t");
                if (t != null) existingToken = t;
            }
        } catch (Exception ignored) {}
        final String savedToken = existingToken;

        new Thread(() -> {
            ExecutorService pool = Executors.newFixedThreadPool(24);
            AtomicReference<String> foundIp = new AtomicReference<>(null);
            for (int i = 1; i <= 254; i++) {
                final String host = prefix + i;
                pool.submit(() -> {
                    if (foundIp.get() != null) return;
                    HttpURLConnection conn = null;
                    try {
                        URL u = new URL("http://" + host + ":" + DEFAULT_PORT + "/api/ping");
                        conn = (HttpURLConnection) u.openConnection();
                        conn.setConnectTimeout(260);
                        conn.setReadTimeout(260);
                        conn.setRequestMethod("GET");
                        if (conn.getResponseCode() == 200) {
                            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                            StringBuilder sb = new StringBuilder();
                            String line;
                            while ((line = br.readLine()) != null) sb.append(line);
                            br.close();
                            if (sb.toString().contains("SmartTV_CtrlT")) {
                                foundIp.compareAndSet(null, host);
                            }
                        }
                    } catch (Exception ignored) {
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                });
            }
            pool.shutdown();
            try {
                pool.awaitTermination(8, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {}

            final String ip = foundIp.get();
            ui.post(() -> {
                scanning = false;
                scanBtn.setEnabled(true);
                if (ip != null) {
                    String built = "http://" + ip + ":" + DEFAULT_PORT + "/r?t=" + savedToken;
                    urlInput.setText(built);
                    urlInput.setSelection(built.length());
                    if (savedToken.isEmpty()) {
                        scanStatus.setText("Topildi: " + ip + " — QR koddan '?t=' kodini oxiriga qo'shing.");
                    } else {
                        scanStatus.setText("Topildi: " + ip + " — Ulanish tugmasini bosing!");
                    }
                } else {
                    scanStatus.setText("TV topilmadi. SmartTV_CtrlT.exe yoniqligini tekshiring.");
                }
            });
        }).start();
    }

    private byte[] parseMacBytes(String macRaw) {
        if (macRaw == null) return null;
        String hex = macRaw.replaceAll("[^0-9A-Fa-f]", "");
        if (hex.length() != 12) return null;
        byte[] out = new byte[6];
        for (int i = 0; i < 6; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private void sendWakeOnLan() {
        String macText = macInput != null ? macInput.getText().toString().trim() : "";
        byte[] mac = parseMacBytes(macText);
        if (mac == null) {
            Toast.makeText(this, "MAC manzil noto'g'ri (masalan: AA:BB:CC:DD:EE:FF)", Toast.LENGTH_LONG).show();
            return;
        }
        prefs.edit().putString(KEY_MAC, macText.toUpperCase()).apply();
        scanStatus.setText("Wake-on-LAN paketi yuborilmoqda...");

        new Thread(() -> {
            byte[] magic = new byte[6 + 16 * 6];
            for (int i = 0; i < 6; i++) magic[i] = (byte) 0xFF;
            for (int i = 6; i < magic.length; i += 6) {
                System.arraycopy(mac, 0, magic, i, 6);
            }
            boolean sent = false;
            String prefix = getLocalIpv4Prefix();
            List<String> targets = new ArrayList<>();
            targets.add("255.255.255.255");
            if (prefix != null) {
                targets.add(prefix + "255");
            }
            int[] ports = {9, 7};
            DatagramSocket sock = null;
            try {
                sock = new DatagramSocket();
                sock.setBroadcast(true);
                for (String host : targets) {
                    for (int port : ports) {
                        try {
                            InetAddress addr = InetAddress.getByName(host);
                            DatagramPacket pkt = new DatagramPacket(magic, magic.length, addr, port);
                            sock.send(pkt);
                            sent = true;
                        } catch (Exception ignored) {}
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (sock != null) sock.close();
            }
            final boolean ok = sent;
            ui.post(() -> {
                if (ok) {
                    scanStatus.setText("WOL yuborildi! Kompyuter BIOS/LAN da yoqilgan bo'lsa 5-20s da yonadi.");
                    Toast.makeText(this, "Kompyuterni yoqish signali yuborildi", Toast.LENGTH_SHORT).show();
                } else {
                    scanStatus.setText("WOL yuborilmadi. Wi-Fi tarmoqni tekshiring.");
                }
            });
        }).start();
    }

        private void connectUsingBestMethod() {
        String target = resolveTargetUrl();
        if (target.isEmpty()) {
            Toast.makeText(this, "Kod, Tunnel linki, QR yoki Wi-Fi (LAN) manzilni kiriting", Toast.LENGTH_LONG).show();
            return;
        }
        if (urlInput != null && urlInput.getText().toString().trim().isEmpty()) {
            urlInput.setText(target);
        }
        openTvUrl(target, true);
    }

    private void openQrIntentOrParse() {
        String qr = qrInput != null ? qrInput.getText().toString().trim() : "";
        if (!qr.isEmpty()) {
            connectUsingBestMethod();
            return;
        }
        try {
            Intent intent = new Intent("com.google.zxing.client.android.SCAN");
            intent.putExtra("SCAN_MODE", "QR_CODE_MODE");
            startActivityForResult(intent, 7710);
        } catch (Exception e) {
            Toast.makeText(this, "QR matnini yuqoridagi maydonga qo'ying yoki kameradan nusxalang", Toast.LENGTH_LONG).show();
        }
    }

    private void applyTenFpsClientPacing() {
        if (webView == null) return;
        String js = "(function(){"
                + "window.__smartTvTargetFps=" + TARGET_FPS + ";"
                + "if(window.__smartTvFpsTimer)clearInterval(window.__smartTvFpsTimer);"
                + "window.__smartTvFpsTimer=setInterval(function(){"
                + "var imgs=document.querySelectorAll('img');"
                + "for(var i=0;i<imgs.length;i++){"
                + "var s=imgs[i].getAttribute('src')||'';"
                + "if(s.indexOf('frame.jpg')!==-1){"
                + "var base=s.split('?')[0];"
                + "imgs[i].src=base+'?fps=" + TARGET_FPS + "&t='+Date.now();"
                + "}"
                + "}"
                + "},100);"
                + "})();";
        webView.evaluateJavascript(js, null);
    }

    private String resolveTargetUrl() {
        String raw = "";
        if (urlInput != null) {
            raw = urlInput.getText().toString().trim();
        }
        if (raw.isEmpty() && qrInput != null) {
            raw = qrInput.getText().toString().trim();
        }
        if (raw.isEmpty() && codeInput != null) {
            String code = codeInput.getText().toString().trim();
            if (!code.isEmpty()) {
                return "http://127.0.0.1:17865/?code=" + code;
            }
        }
        if (raw.isEmpty() && tunnelInput != null) {
            raw = tunnelInput.getText().toString().trim();
        }
        if (!raw.isEmpty() && !raw.startsWith("http://") && !raw.startsWith("https://")) {
            if (raw.startsWith("{")) {
                try {
                    org.json.JSONObject obj = new org.json.JSONObject(raw);
                    if (obj.has("url")) raw = obj.optString("url", "");
                    else if (obj.has("tunnel")) raw = obj.optString("tunnel", "");
                } catch (Exception ignored) {
                }
            }
        }
        if (!raw.isEmpty() && !raw.startsWith("http://") && !raw.startsWith("https://")) {
            raw = "http://" + raw;
        }
        return raw;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (inWebMode && errorOverlay.getVisibility() != View.VISIBLE) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                webView.evaluateJavascript("window.smartTvHwKey && window.smartTvHwKey('vol_up');", null);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                webView.evaluateJavascript("window.smartTvHwKey && window.smartTvHwKey('vol_down');", null);
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onBackPressed() {
        if (isFullscreenMode) {
            applyImmersiveFullscreen(false);
            Toast.makeText(this, "To'liq ekrandan chiqildi", Toast.LENGTH_SHORT).show();
            return;
        }
        if (inWebMode) {
            long now = System.currentTimeMillis();
            if (now - lastBackPressMs < 1300) {
                showConnectScreen();
                return;
            }
            lastBackPressMs = now;
            webView.evaluateJavascript("window.smartTvPhoneBack && window.smartTvPhoneBack();", null);
            Toast.makeText(this, "TV da orqaga • 2 marta = Manzil", Toast.LENGTH_SHORT).show();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
        }
        super.onDestroy();
    }
}
