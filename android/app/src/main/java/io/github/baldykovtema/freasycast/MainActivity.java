package io.github.baldykovtema.freasycast;

import android.Manifest;
import android.app.Activity;
import android.app.UiModeManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;

/** Экран телефона: находит телевизоры в Wi-Fi и запускает трансляцию. */
public class MainActivity extends Activity {
    private static final int REQ_CAPTURE = 1, REQ_PERMS = 2;
    private static final int BG = 0xff0f1117, CARD = 0xff1a1d27, ACCENT = 0xff8b5cf6, SOFT = 0xffa1a1aa;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView statusText, searchText;
    private Button stopButton;
    private LinearLayout tvList;
    private EditText ipField;
    private CheckBox audioBox;
    private SharedPreferences prefs;

    private NsdManager nsd;
    private NsdManager.DiscoveryListener discovery;
    private final ArrayDeque<NsdServiceInfo> resolveQueue = new ArrayDeque<>();
    private boolean resolving;
    private final Map<String, String[]> tvs = new LinkedHashMap<>(); // имя -> {host, port}

    private String pendingHost, pendingName;
    private int pendingPort;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        UiModeManager um = getSystemService(UiModeManager.class);
        if (um != null && um.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) {
            startActivity(new Intent(this, ReceiverActivity.class));
            finish();
            return;
        }
        prefs = getSharedPreferences("cast", MODE_PRIVATE);
        buildUi();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = dp(20);
        col.setPadding(p, p, p, p);
        scroll.addView(col);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            col.setPadding(p, p + insets.getSystemWindowInsetTop(), p, p + insets.getSystemWindowInsetBottom());
            return insets;
        });

        TextView title = text("✦ FreasyCast", 30, Color.WHITE, true);
        col.addView(title);
        TextView sub = text("Экран телефона на Google TV", 16, 0xffc4b5fd, false);
        sub.setPadding(0, dp(2), 0, dp(18));
        col.addView(sub);

        statusText = text("", 15, Color.WHITE, false);
        statusText.setBackground(round(CARD, 14));
        statusText.setPadding(dp(14), dp(12), dp(14), dp(12));
        col.addView(statusText, lp(dp(12)));

        stopButton = button("Остановить трансляцию", 0xffdc2626);
        stopButton.setOnClickListener(v -> startService(new Intent(this, CastService.class).setAction(CastService.ACTION_STOP)));
        col.addView(stopButton, lp(dp(18)));

        col.addView(text("Телевизоры в этой Wi-Fi сети", 18, Color.WHITE, true), lp(dp(8)));
        tvList = new LinearLayout(this);
        tvList.setOrientation(LinearLayout.VERTICAL);
        col.addView(tvList);
        searchText = text("Ищу телевизоры… Открой FreasyCast на Google TV.", 14, SOFT, false);
        col.addView(searchText, lp(dp(18)));

        audioBox = new CheckBox(this);
        audioBox.setText("Передавать звук (Android 10+)");
        audioBox.setTextColor(Color.WHITE);
        audioBox.setChecked(Build.VERSION.SDK_INT >= 29 && prefs.getBoolean("audio", true));
        audioBox.setEnabled(Build.VERSION.SDK_INT >= 29);
        audioBox.setOnCheckedChangeListener((v, c) -> prefs.edit().putBoolean("audio", c).apply());
        col.addView(audioBox, lp(dp(18)));

        col.addView(text("Подключиться по адресу", 18, Color.WHITE, true), lp(dp(4)));
        col.addView(text("Адрес написан на экране телевизора.", 13, SOFT, false), lp(dp(8)));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        ipField = new EditText(this);
        ipField.setHint("192.168.1.20");
        ipField.setHintTextColor(0xff52525b);
        ipField.setTextColor(Color.WHITE);
        ipField.setSingleLine(true);
        ipField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        ipField.setText(prefs.getString("ip", ""));
        ipField.setBackground(round(CARD, 12));
        ipField.setPadding(dp(14), dp(12), dp(14), dp(12));
        row.addView(ipField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button go = button("Вперёд", ACCENT);
        go.setOnClickListener(v -> connectManual());
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gl.leftMargin = dp(10);
        row.addView(go, gl);
        col.addView(row, lp(dp(26)));

        Button tvMode = button("Это устройство — телевизор (приём)", 0xff27272a);
        tvMode.setOnClickListener(v -> startActivity(new Intent(this, ReceiverActivity.class)));
        col.addView(tvMode, lp(dp(14)));

        TextView help = text("Как это работает: установи FreasyCast и на телефон, и на Google TV " +
                "(страница " + Proto.SITE + "). Открой приложение на телевизоре, потом здесь выбери телевизор " +
                "и разреши запись экрана. Телефон и телевизор должны быть в одной Wi-Fi сети.", 13, SOFT, false);
        help.setLineSpacing(dp(3), 1f);
        col.addView(help);

        setContentView(scroll);
    }

    // ---------- Поиск телевизоров ----------

    @Override protected void onResume() {
        super.onResume();
        if (statusText == null) return;
        CastService.onChange = this::refresh;
        refresh();
        startDiscovery();
    }

    @Override protected void onPause() {
        CastService.onChange = null;
        stopDiscovery();
        super.onPause();
    }

    private void startDiscovery() {
        nsd = getSystemService(NsdManager.class);
        tvs.clear();
        renderTvs();
        discovery = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String t, int c) { ui.post(() -> searchText.setText("Поиск не запустился. Введи адрес вручную.")); }
            @Override public void onStopDiscoveryFailed(String t, int c) {}
            @Override public void onDiscoveryStarted(String t) {}
            @Override public void onDiscoveryStopped(String t) {}
            @Override public void onServiceFound(NsdServiceInfo s) { ui.post(() -> { resolveQueue.add(s); nextResolve(); }); }
            @Override public void onServiceLost(NsdServiceInfo s) { ui.post(() -> { tvs.remove(s.getServiceName()); renderTvs(); }); }
        };
        try { nsd.discoverServices(Proto.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery); }
        catch (Exception e) { discovery = null; }
    }

    private void stopDiscovery() {
        if (nsd != null && discovery != null) {
            try { nsd.stopServiceDiscovery(discovery); } catch (Exception ignored) {}
        }
        discovery = null;
        resolveQueue.clear();
        resolving = false;
    }

    @SuppressWarnings("deprecation")
    private void nextResolve() {
        if (resolving || discovery == null) return;
        NsdServiceInfo s = resolveQueue.poll();
        if (s == null) return;
        resolving = true;
        nsd.resolveService(s, new NsdManager.ResolveListener() {
            @Override public void onResolveFailed(NsdServiceInfo si, int code) {
                ui.post(() -> { resolving = false; nextResolve(); });
            }
            @Override public void onServiceResolved(NsdServiceInfo si) {
                ui.post(() -> {
                    resolving = false;
                    if (si.getHost() != null && discovery != null) {
                        tvs.put(si.getServiceName(), new String[]{si.getHost().getHostAddress(), String.valueOf(si.getPort())});
                        renderTvs();
                    }
                    nextResolve();
                });
            }
        });
    }

    private void renderTvs() {
        tvList.removeAllViews();
        for (Map.Entry<String, String[]> e : tvs.entrySet()) {
            String name = e.getKey();
            String host = e.getValue()[0];
            int port = Integer.parseInt(e.getValue()[1]);
            Button bt = button("📺  " + name, ACCENT);
            bt.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            bt.setOnClickListener(v -> begin(host, port, name));
            tvList.addView(bt, lp(dp(10)));
        }
        searchText.setText(tvs.isEmpty() ? "Ищу телевизоры… Открой FreasyCast на Google TV." : "Нажми на телевизор, чтобы начать.");
    }

    private void connectManual() {
        String s = ipField.getText().toString().trim();
        if (s.isEmpty()) { ipField.setError("Введи адрес с экрана телевизора"); return; }
        prefs.edit().putString("ip", s).apply();
        String host = s;
        int port = Proto.PORT;
        int colon = s.lastIndexOf(':');
        if (colon > 0) {
            host = s.substring(0, colon);
            try { port = Integer.parseInt(s.substring(colon + 1)); } catch (NumberFormatException ignored) {}
        }
        begin(host, port, host);
    }

    // ---------- Запуск трансляции ----------

    private void begin(String host, int port, String name) {
        pendingHost = host; pendingPort = port; pendingName = name;
        java.util.ArrayList<String> need = new java.util.ArrayList<>();
        if (audioBox.isChecked() && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_PERMS);
        else askCapture();
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code == REQ_PERMS) askCapture();
    }

    private void askCapture() {
        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_CAPTURE) return;
        if (res != RESULT_OK || data == null) {
            CastService.status = "Запись экрана не разрешена";
            refresh();
            return;
        }
        Intent i = new Intent(this, CastService.class)
                .putExtra(CastService.EXTRA_HOST, pendingHost)
                .putExtra(CastService.EXTRA_PORT, pendingPort)
                .putExtra(CastService.EXTRA_NAME, pendingName)
                .putExtra(CastService.EXTRA_CODE, res)
                .putExtra(CastService.EXTRA_DATA, data)
                .putExtra(CastService.EXTRA_AUDIO, audioBox.isChecked());
        startForegroundService(i);
        CastService.status = "Подключение к " + pendingName + "…";
        refresh();
    }

    private void refresh() {
        String s = CastService.status;
        statusText.setText(s == null || s.isEmpty() ? "Выбери телевизор ниже, чтобы показать на нём экран телефона." : s);
        stopButton.setVisibility(CastService.running ? View.VISIBLE : View.GONE);
    }

    // ---------- Вид ----------

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button button(String s, int color) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setBackground(round(color, 14));
        b.setPadding(dp(18), dp(14), dp(18), dp(14));
        b.setStateListAnimator(null);
        return b;
    }

    private GradientDrawable round(int color, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }

    private LinearLayout.LayoutParams lp(int bottom) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l.bottomMargin = bottom;
        return l;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
