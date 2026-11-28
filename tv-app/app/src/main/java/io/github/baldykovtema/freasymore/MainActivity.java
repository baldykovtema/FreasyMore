package io.github.baldykovtema.freasymore;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * FreasyMore TV: меню всех игр. Само меню и список игр живут на сайте (tv/ и apps.json),
 * поэтому новые игры появляются без обновления приложения.
 * Веб-игры открываются здесь же; «Назад» в игре — в её лобби, из лобби — в меню, из меню — выход.
 * Отдельные Android-приложения (FreasyCast) меню умеет запускать и ставить.
 */
public class MainActivity extends Activity {
    static final String SITE = "https://baldykovtema.github.io/FreasyMore/";
    static final String HOME = SITE + "tv/";
    static final String ACTION_INSTALL = "io.github.baldykovtema.freasymore.INSTALL_STATUS";
    WebView web;
    volatile boolean installing = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#0f1117"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new Bridge(), "FreasyTV");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !r.getUrl().toString().startsWith(SITE); // чужие ссылки не открываем
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) v.loadDataWithBaseURL(SITE, OFFLINE, "text/html", "UTF-8", null);
            }
        });
        setContentView(web);
        web.requestFocus(View.FOCUS_DOWN);
        web.loadUrl(HOME);
        hideBars();
        handleInstallStatus(getIntent());
    }

    void hideBars() {
        web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) hideBars(); }

    boolean atHome() { String u = web.getUrl(); return u == null || u.startsWith(HOME) || !u.startsWith(SITE); }

    void js(String code) { runOnUiThread(() -> web.evaluateJavascript(code, null)); }
    static String q(String s) { return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'"; }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_UP) {
                if (atHome()) finish();
                else web.evaluateJavascript("(typeof phase!=='undefined'&&typeof toLobby==='function'&&phase!=='lobby')?(toLobby(),'1'):'0'", r -> {
                    if (!"\"1\"".equals(r)) { web.loadUrl(HOME); web.clearHistory(); }
                });
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_BUTTON_A || k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (e.getAction() == KeyEvent.ACTION_UP) web.evaluateJavascript("dispatchEvent(new KeyboardEvent('keydown',{key:'Enter'}))", null);
            return true;
        }
        // стрелки пульта отдаём странице сами — иначе WebView может съесть их для прокрутки/фокуса
        String arrow = k == KeyEvent.KEYCODE_DPAD_UP ? "ArrowUp" : k == KeyEvent.KEYCODE_DPAD_DOWN ? "ArrowDown"
                : k == KeyEvent.KEYCODE_DPAD_LEFT ? "ArrowLeft" : k == KeyEvent.KEYCODE_DPAD_RIGHT ? "ArrowRight" : null;
        if (arrow != null) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) web.evaluateJavascript("dispatchEvent(new KeyboardEvent('keydown',{key:'" + arrow + "'}))", null);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override protected void onResume() {
        super.onResume(); web.onResume();
        js("window.onTvResume&&onTvResume()");
    }
    @Override protected void onPause() { web.onPause(); super.onPause(); }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); handleInstallStatus(i); }

    /** Ответ системного установщика. */
    void handleInstallStatus(Intent i) {
        if (i == null || !ACTION_INSTALL.equals(i.getAction())) return;
        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
        String pkg = i.getStringExtra("pkg");
        if (pkg == null) pkg = "";
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) { confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(confirm); }
            return;
        }
        installing = false;
        if (st == PackageInstaller.STATUS_SUCCESS) js("window.onTvResume&&onTvResume()");
        else js("window.onInstallError&&onInstallError(" + q(pkg) + "," + q(st == PackageInstaller.STATUS_FAILURE_ABORTED ? "Установка отменена" : "Не получилось установить") + ")");
    }

    class Bridge {
        @JavascriptInterface public boolean isInstalled(String pkg) {
            try { getPackageManager().getPackageInfo(pkg, 0); return true; } catch (PackageManager.NameNotFoundException e) { return false; }
        }
        @JavascriptInterface public boolean launch(String pkg) {
            PackageManager pm = getPackageManager();
            Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) return false;
            startActivity(i); return true;
        }
        @JavascriptInterface public String version() { return "1.0"; }
        /** Скачивает APK с сайта FreasyMore прямо в системный установщик. */
        @JavascriptInterface public void install(String pkg, String url) {
            if (!url.startsWith(SITE) || !url.endsWith(".apk")) { js("onInstallError(" + q(pkg) + ",'Чужой файл')"); return; }
            if (installing) return;
            installing = true;
            new Thread(() -> {
                PackageInstaller.Session session = null;
                try {
                    PackageInstaller pi = getPackageManager().getPackageInstaller();
                    PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                    p.setAppPackageName(pkg);
                    session = pi.openSession(pi.createSession(p));
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(15000); c.setReadTimeout(30000);
                    long total = c.getContentLengthLong(), done = 0; int last = -1;
                    try (InputStream in = c.getInputStream(); OutputStream out = session.openWrite("app.apk", 0, total > 0 ? total : -1)) {
                        byte[] buf = new byte[65536]; int n;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n); done += n;
                            int pct = total > 0 ? (int) (done * 99 / total) : 50;
                            if (pct != last) { last = pct; js("onInstallProgress(" + q(pkg) + "," + pct + ")"); }
                        }
                        session.fsync(out);
                    }
                    js("onInstallProgress(" + q(pkg) + ",100)");
                    Intent back = new Intent(MainActivity.this, MainActivity.class).setAction(ACTION_INSTALL).putExtra("pkg", pkg)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                    session.commit(PendingIntent.getActivity(MainActivity.this, 1, back, flags).getIntentSender());
                    session.close();
                } catch (Exception e) {
                    installing = false;
                    if (session != null) try { session.abandon(); } catch (Exception ignored) {}
                    js("onInstallError(" + q(pkg) + ",'Нет связи. Попробуй ещё раз')");
                }
            }).start();
        }
    }

    static final String OFFLINE = "<html><body style='margin:0;background:#0f1117;color:#fff;font-family:sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;text-align:center'>"
            + "<div><div style='font-size:72px'>📡</div><h1>Нет интернета</h1><p style='color:#aaa;font-size:22px'>Играм FreasyMore нужен интернет.<br>Проверь Wi-Fi и нажми OK.</p></div>"
            + "<script>addEventListener('keydown',function(){location.href='" + HOME + "'});</script></body></html>";
}
