package io.github.baldykovtema.freasycast;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;

/** Экран телевизора: ждёт телефон и показывает его экран. */
public class ReceiverActivity extends Activity implements SurfaceHolder.Callback, AirPlayServer.Screen {
    /** Тот, кто сейчас показывает картинку (телефон FreasyCast или iPhone по AirPlay). */
    interface Owner { void kick(); }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private SurfaceView surfaceView;
    private LinearLayout infoPanel;
    private TextView stateText, addrText;
    private volatile android.view.Surface surface;
    private final Object surfaceLock = new Object();

    private volatile boolean serving;
    private ServerSocket server;
    private Thread acceptThread;
    private Owner owner;
    private AirPlayServer airPlay;
    private NsdManager nsd;
    private NsdManager.RegistrationListener regListener;
    private WifiManager.WifiLock wifiLock;
    private String deviceName;
    private int videoW, videoH;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        deviceName = Settings.Global.getString(getContentResolver(), "device_name");
        if (deviceName == null || deviceName.isEmpty()) deviceName = Build.MODEL;

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        surfaceView = new SurfaceView(this);
        surfaceView.getHolder().addCallback(this);
        root.addView(surfaceView, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        infoPanel = new LinearLayout(this);
        infoPanel.setOrientation(LinearLayout.VERTICAL);
        infoPanel.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff1a1033, 0xff0f1117, 0xff10213a});
        infoPanel.setBackground(bg);
        int p = dp(48);
        infoPanel.setPadding(p, p, p, p);

        TextView logo = text("✦ FreasyCast", 54, 0xffffffff, true);
        infoPanel.addView(logo);
        TextView sub = text("Экран телефона на телевизоре", 22, 0xffc4b5fd, false);
        sub.setPadding(0, dp(6), 0, dp(36));
        infoPanel.addView(sub);
        stateText = text("Телевизор готов: " + deviceName, 30, 0xffffffff, true);
        infoPanel.addView(stateText);
        addrText = text("", 22, 0xffa1a1aa, false);
        addrText.setPadding(0, dp(10), 0, dp(36));
        infoPanel.addView(addrText);
        TextView steps = text(
                "1. Установи FreasyCast на телефон Android: " + Proto.SITE + "\n" +
                "2. Подключи телефон к той же Wi-Fi сети, что и телевизор\n" +
                "3. Открой FreasyCast на телефоне и выбери «" + deviceName + "»\n" +
                "iPhone и iPad: Пункт управления → Повтор экрана → «" + deviceName + "»", 20, 0xffd4d4d8, false);
        steps.setGravity(Gravity.START);
        steps.setLineSpacing(dp(6), 1f);
        infoPanel.addView(steps);
        root.addView(infoPanel, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onStart() {
        super.onStart();
        startServer();
    }

    @Override protected void onStop() {
        stopServer();
        super.onStop();
    }

    // ---------- Сервер ----------

    private void startServer() {
        serving = true;
        showWaiting();
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            int mode = Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            wifiLock = wm.createWifiLock(mode, "freasycast-tv");
            wifiLock.acquire();
        }
        acceptThread = new Thread(this::acceptLoop, "tv-accept");
        acceptThread.start();
        airPlay = new AirPlayServer(this, this, deviceName);
        airPlay.start();
    }

    private void stopServer() {
        serving = false;
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        if (airPlay != null) airPlay.stop();
        airPlay = null;
        Owner o;
        synchronized (this) { o = owner; owner = null; }
        if (o != null) o.kick();
        if (nsd != null && regListener != null) {
            try { nsd.unregisterService(regListener); } catch (Exception ignored) {}
        }
        regListener = null;
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
    }

    private void acceptLoop() {
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            try { ss.bind(new InetSocketAddress(Proto.PORT)); }
            catch (IOException e) { ss.bind(new InetSocketAddress(0)); }
            server = ss;
            int port = ss.getLocalPort();
            ui.post(() -> { showAddress(port); register(port); });
            while (serving) {
                Socket c = ss.accept();
                new Thread(() -> handle(c), "tv-client").start();
            }
        } catch (IOException e) {
            if (serving) ui.post(() -> stateText.setText("Ошибка сети: " + e.getMessage()));
        }
    }

    private void showAddress(int port) {
        String ip = Proto.localIp();
        addrText.setText(ip == null ? "Подключи телевизор к Wi-Fi" : "Адрес для ручного подключения: " + ip + (port == Proto.PORT ? "" : ":" + port));
    }

    private void register(int port) {
        if (!serving) return;
        nsd = getSystemService(NsdManager.class);
        NsdServiceInfo si = new NsdServiceInfo();
        si.setServiceName(deviceName);
        si.setServiceType(Proto.SERVICE_TYPE);
        si.setPort(port);
        regListener = new NsdManager.RegistrationListener() {
            @Override public void onRegistrationFailed(NsdServiceInfo s, int code) {}
            @Override public void onUnregistrationFailed(NsdServiceInfo s, int code) {}
            @Override public void onServiceRegistered(NsdServiceInfo s) {}
            @Override public void onServiceUnregistered(NsdServiceInfo s) {}
        };
        try { nsd.registerService(si, NsdManager.PROTOCOL_DNS_SD, regListener); } catch (Exception ignored) {}
    }

    // ---------- Приём потока ----------

    private void handle(Socket c) {
        Decoder dec = null;
        AudioTrack track = null;
        Owner me = () -> { try { c.close(); } catch (IOException ignored) {} };
        try {
            c.setTcpNoDelay(true);
            c.setReceiveBufferSize(1024 * 1024);
            DataInputStream in = new DataInputStream(new BufferedInputStream(c.getInputStream(), 256 * 1024));
            if (!Proto.MAGIC.equals(in.readUTF())) return;
            String phone = in.readUTF();
            claim(me, phone);
            byte[] buf = new byte[1024 * 1024];
            while (serving && !c.isClosed()) {
                int type = in.readUnsignedByte();
                int len = in.readInt();
                long pts = in.readLong();
                if (len < 0 || len > Proto.MAX_MESSAGE) throw new IOException("bad message");
                if (buf.length < len) buf = new byte[len + 65536];
                in.readFully(buf, 0, len);
                switch (type) {
                    case Proto.VIDEO_FORMAT: {
                        ByteBuffer bb = ByteBuffer.wrap(buf, 0, len);
                        int w = bb.getInt(), h = bb.getInt();
                        if (dec != null) dec.release();
                        dec = openVideo(me, w, h);
                        break;
                    }
                    case Proto.VIDEO: {
                        if (dec == null || len < 4) break;
                        int flags = ((buf[0] & 0xff) << 24) | ((buf[1] & 0xff) << 16) | ((buf[2] & 0xff) << 8) | (buf[3] & 0xff);
                        dec.feed(buf, 4, len - 4, pts, flags);
                        break;
                    }
                    case Proto.AUDIO_FORMAT: {
                        ByteBuffer bb = ByteBuffer.wrap(buf, 0, len);
                        int rate = bb.getInt(), ch = bb.getInt();
                        if (track != null) track.release();
                        track = makeTrack(rate, ch);
                        break;
                    }
                    case Proto.AUDIO:
                        if (track != null) track.write(buf, 0, len, AudioTrack.WRITE_NON_BLOCKING);
                        break;
                    default:
                        break;
                }
            }
        } catch (Exception ignored) {
            // телефон отключился
        } finally {
            if (dec != null) dec.release();
            if (track != null) { try { track.stop(); } catch (Exception ignored) {} track.release(); }
            try { c.close(); } catch (IOException ignored) {}
            release(me);
        }
    }

    private AudioTrack makeTrack(int rate, int channels) {
        int mask = channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
        int min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate).setChannelMask(mask).build())
                .setBufferSizeInBytes(Math.max(min * 2, rate * channels * 2 / 5)) // ~200 мс
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        t.play();
        return t;
    }

    // ---------- Кто владеет экраном ----------

    @Override public void claim(Owner o, String who) {
        Owner prev;
        synchronized (this) { prev = owner; owner = o; }
        if (prev != null && prev != o) prev.kick(); // новое устройство перехватывает экран
        ui.post(() -> stateText.setText("Подключается " + who + "…"));
    }

    @Override public void release(Owner o) {
        synchronized (this) {
            if (owner != o) return;
            owner = null;
        }
        ui.post(this::showWaiting);
    }

    @Override public Decoder openVideo(Owner o, int w, int h) throws Exception {
        synchronized (this) {
            if (owner != o) { Owner prev = owner; owner = o; if (prev != null) prev.kick(); }
        }
        Decoder d = new Decoder(w, h, waitSurface());
        ui.post(() -> showVideo(w, h));
        return d;
    }

    private android.view.Surface waitSurface() throws InterruptedException {
        synchronized (surfaceLock) {
            while (surface == null || !surface.isValid()) surfaceLock.wait(500);
            return surface;
        }
    }

    private void showVideo(int w, int h) {
        videoW = w; videoH = h;
        infoPanel.setVisibility(View.GONE);
        fitSurface();
    }

    private void showWaiting() {
        stateText.setText("Телевизор готов: " + deviceName);
        infoPanel.setVisibility(View.VISIBLE);
    }

    private void fitSurface() {
        int rw = root.getWidth(), rh = root.getHeight();
        if (rw == 0 || rh == 0 || videoW == 0 || videoH == 0) { root.post(this::fitSurface); return; }
        double s = Math.min((double) rw / videoW, (double) rh / videoH);
        int w = (int) Math.round(videoW * s), h = (int) Math.round(videoH * s);
        surfaceView.setLayoutParams(new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
    }

    @Override public void surfaceCreated(SurfaceHolder h) {
        synchronized (surfaceLock) { surface = h.getSurface(); surfaceLock.notifyAll(); }
    }
    @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) {
        synchronized (surfaceLock) { surface = h.getSurface(); surfaceLock.notifyAll(); }
    }
    @Override public void surfaceDestroyed(SurfaceHolder h) {
        synchronized (surfaceLock) { surface = null; }
    }

    /** Аппаратный H.264-декодер, рисующий прямо на экран. */
    static final class Decoder {
        private final MediaCodec codec;
        private volatile boolean alive = true;
        private final Thread outThread;

        Decoder(int w, int h, android.view.Surface s) throws IOException {
            MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Math.max(w * h, 1 << 20));
            f.setInteger(MediaFormat.KEY_PRIORITY, 0);
            if (Build.VERSION.SDK_INT >= 30) f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
            codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            try {
                codec.configure(f, s, null, 0);
            } catch (Exception e) {
                f.removeKey(MediaFormat.KEY_LOW_LATENCY);
                codec.configure(f, s, null, 0);
            }
            codec.start();
            outThread = new Thread(this::drain, "tv-dec");
            outThread.start();
        }

        void feed(byte[] data, int off, int len, long pts, int flags) {
            if (!alive) return;
            try {
                int idx = -1;
                for (int i = 0; i < 50 && alive && idx < 0; i++) idx = codec.dequeueInputBuffer(20_000);
                if (idx < 0) return;
                ByteBuffer ib = codec.getInputBuffer(idx);
                ib.clear();
                ib.put(data, off, Math.min(len, ib.remaining()));
                int qf = (flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0 ? MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                        : (flags & MediaCodec.BUFFER_FLAG_KEY_FRAME);
                codec.queueInputBuffer(idx, 0, Math.min(len, ib.capacity()), pts, qf);
            } catch (Exception ignored) {}
        }

        private void drain() {
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (alive) {
                try {
                    int idx = codec.dequeueOutputBuffer(info, 20_000);
                    if (idx >= 0) codec.releaseOutputBuffer(idx, true);
                } catch (Exception e) {
                    if (!alive) break;
                    try { Thread.sleep(10); } catch (InterruptedException ie) { break; }
                }
            }
        }

        void release() {
            alive = false;
            try { outThread.join(500); } catch (InterruptedException ignored) {}
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
        }
    }
}
