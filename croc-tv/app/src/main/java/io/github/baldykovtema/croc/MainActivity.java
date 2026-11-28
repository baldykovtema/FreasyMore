package io.github.baldykovtema.croc;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** Телевизор: открывает «Крокодила» на весь экран. Пульт: OK — старт, ◀ ▶ — слова, ▲ ▼ — время, Назад — в меню. */
public class MainActivity extends Activity {
    static final String URL = "https://baldykovtema.github.io/FreasyMore/croc/?app=tv";
    WebView web;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) v.loadData(OFFLINE, "text/html; charset=utf-8", "UTF-8");
            }
        });
        setContentView(web);
        web.requestFocus(View.FOCUS_DOWN);
        web.loadUrl(URL);
        hideBars();
    }

    void hideBars() {
        web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) hideBars(); }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_UP) {
                // во время игры «Назад» возвращает в меню, в меню — выходит из приложения
                web.evaluateJavascript("(typeof phase!=='undefined'&&phase!=='lobby')?(toLobby(),'1'):'0'", r -> {
                    if (!"\"1\"".equals(r)) finish();
                });
            }
            return true;
        }
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_BUTTON_A || k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (e.getAction() == KeyEvent.ACTION_UP)
                web.evaluateJavascript("dispatchEvent(new KeyboardEvent('keydown',{key:'Enter'}))", null);
            return true;
        }
        // стрелки пульта отдаём странице сами — иначе WebView может съесть их для прокрутки/фокуса
        String arrow = k == KeyEvent.KEYCODE_DPAD_UP ? "ArrowUp" : k == KeyEvent.KEYCODE_DPAD_DOWN ? "ArrowDown"
                : k == KeyEvent.KEYCODE_DPAD_LEFT ? "ArrowLeft" : k == KeyEvent.KEYCODE_DPAD_RIGHT ? "ArrowRight" : null;
        if (arrow != null) {
            if (e.getAction() == KeyEvent.ACTION_DOWN)
                web.evaluateJavascript("dispatchEvent(new KeyboardEvent('keydown',{key:'" + arrow + "'}))", null);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override protected void onResume() { super.onResume(); web.onResume(); }
    @Override protected void onPause() { web.onPause(); super.onPause(); }

    static final String OFFLINE = "<html><body style='margin:0;background:#0f1117;color:#fff;font-family:sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;text-align:center'>"
            + "<div><div style='font-size:72px'>📡</div><h1>Нет интернета</h1><p style='color:#aaa;font-size:22px'>Крокодилу нужен интернет, чтобы телефоны могли подключиться.<br>Проверь Wi-Fi и нажми OK.</p></div>"
            + "<script>addEventListener('keydown',function(){location.href='" + URL + "'});</script></body></html>";
}
