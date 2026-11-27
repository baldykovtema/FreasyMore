package io.github.baldykovtema.freasycast;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Surface;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;

/** Захватывает экран телефона, кодирует в H.264 и отправляет на телевизор. */
public class CastService extends Service {
    static final String ACTION_STOP = "io.github.baldykovtema.freasycast.STOP";
    static final String EXTRA_HOST = "host", EXTRA_PORT = "port", EXTRA_NAME = "name",
            EXTRA_CODE = "code", EXTRA_DATA = "data", EXTRA_AUDIO = "audio";

    // Состояние для экрана приложения.
    static volatile boolean running;
    static volatile String status = "";
    static volatile Runnable onChange;

    private static final int NOTIF_ID = 1;
    private static final int[] MAX_SIDES = {1920, 1600, 1280, 960};

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread worker;
    private Handler wh;
    private MediaProjection projection;
    private VirtualDisplay display;
    private MediaCodec codec;
    private Surface inputSurface;
    private Thread encThread, audioThread, netThread;
    private volatile boolean encRunning, active;
    private Socket socket;
    private DataOutputStream out;
    private int curW, curH, curDpi, sideIndex;
    private boolean curPortrait;
    private DisplayManager.DisplayListener rotationListener;
    private WifiManager.WifiLock wifiLock;
    private String tvName = "телевизор";

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            stopCast(null);
            return START_NOT_STICKY;
        }
        if (active) stopCast(null);
        String host = intent.getStringExtra(EXTRA_HOST);
        int port = intent.getIntExtra(EXTRA_PORT, Proto.PORT);
        String name = intent.getStringExtra(EXTRA_NAME);
        if (name != null) tvName = name;
        boolean audio = intent.getBooleanExtra(EXTRA_AUDIO, false) && Build.VERSION.SDK_INT >= 29
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        int code = intent.getIntExtra(EXTRA_CODE, 0);
        Intent data = intent.getParcelableExtra(EXTRA_DATA);

        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
        if (audio && Build.VERSION.SDK_INT >= 30) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, notification("Подключение к " + tvName + "…"), type);
            else startForeground(NOTIF_ID, notification("Подключение к " + tvName + "…"));
        } catch (Exception e) {
            if (audio) { // без звука, если система не дала тип «микрофон»
                audio = false;
                try { startForeground(NOTIF_ID, notification("Подключение…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION); }
                catch (Exception e2) { stopCast("Не удалось запустить трансляцию"); return START_NOT_STICKY; }
            } else { stopCast("Не удалось запустить трансляцию"); return START_NOT_STICKY; }
        }

        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        try { projection = mpm.getMediaProjection(code, data); } catch (Exception e) { projection = null; }
        if (projection == null) { stopCast("Нет разрешения на запись экрана"); return START_NOT_STICKY; }

        active = true;
        running = true;
        setStatus("Подключение к " + tvName + "…");
        worker = new HandlerThread("cast");
        worker.start();
        wh = new Handler(worker.getLooper());
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { main.post(() -> stopCast(null)); }
        }, wh);

        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            int mode = Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            wifiLock = wm.createWifiLock(mode, "freasycast");
            wifiLock.acquire();
        }

        final boolean withAudio = audio;
        netThread = new Thread(() -> connectAndStart(host, port, withAudio), "cast-net");
        netThread.start();
        return START_NOT_STICKY;
    }

    private void connectAndStart(String host, int port, boolean audio) {
        try {
            Socket s = new Socket();
            s.setTcpNoDelay(true);
            s.setSendBufferSize(512 * 1024);
            s.connect(new InetSocketAddress(host, port), 6000);
            socket = s;
            out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 256 * 1024));
            synchronized (this) {
                out.writeUTF(Proto.MAGIC);
                out.writeUTF(Build.MANUFACTURER + " " + Build.MODEL);
                out.flush();
            }
        } catch (IOException e) {
            main.post(() -> stopCast("Не удалось подключиться к " + tvName + ". Проверь, что FreasyCast открыт на телевизоре и оба устройства в одной Wi-Fi сети."));
            return;
        }
        if (!active) return;
        wh.post(() -> {
            try {
                startVideo();
            } catch (Exception e) {
                main.post(() -> stopCast("Телефон не смог начать запись экрана: " + e.getMessage()));
                return;
            }
            if (audio) startAudio();
            watchRotation();
            setStatus("Идёт трансляция на " + tvName);
            updateNotification("Идёт трансляция на " + tvName);
        });
    }

    // ---------- Видео ----------

    private Display defaultDisplay() {
        return getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
    }

    private boolean computeSize() {
        DisplayMetrics m = new DisplayMetrics();
        defaultDisplay().getRealMetrics(m);
        int w = m.widthPixels, h = m.heightPixels;
        int max = MAX_SIDES[sideIndex];
        int maxShort = max * 9 / 16;
        double scale = Math.min(1.0, Math.min((double) max / Math.max(w, h), (double) maxShort / Math.min(w, h)));
        int nw = Math.max(16, ((int) (w * scale)) / 16 * 16);
        int nh = Math.max(16, ((int) (h * scale)) / 16 * 16);
        boolean changed = nw != curW || nh != curH;
        curW = nw; curH = nh;
        curDpi = Math.max(120, (int) (m.densityDpi * scale));
        curPortrait = h > w;
        return changed;
    }

    private void startVideo() throws IOException {
        computeSize();
        IOException last = null;
        while (true) {
            try {
                startEncoder();
                return;
            } catch (Exception e) {
                releaseEncoder();
                last = new IOException(e.getMessage());
                if (sideIndex + 1 >= MAX_SIDES.length) throw last;
                sideIndex++;
                computeSize();
            }
        }
    }

    private void startEncoder() throws IOException {
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, curW, curH);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        int bitrate = (int) Math.min(12_000_000L, Math.max(3_000_000L, (long) curW * curH * 4));
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, 60);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000);
        f.setInteger(MediaFormat.KEY_PRIORITY, 0);
        f.setInteger(MediaFormat.KEY_LATENCY, 1);
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        inputSurface = codec.createInputSurface();
        codec.start();
        if (display == null) {
            display = projection.createVirtualDisplay("FreasyCast", curW, curH, curDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, inputSurface, null, wh);
        } else {
            display.resize(curW, curH, curDpi);
            display.setSurface(inputSurface);
        }
        ByteBuffer b = ByteBuffer.allocate(8);
        b.putInt(curW).putInt(curH);
        send(Proto.VIDEO_FORMAT, 0, b.array(), 8);
        encRunning = true;
        final MediaCodec c = codec;
        encThread = new Thread(() -> drain(c), "cast-enc");
        encThread.start();
    }

    private void drain(MediaCodec c) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[] buf = new byte[0];
        try {
            while (encRunning) {
                int idx = c.dequeueOutputBuffer(info, 100_000);
                if (idx < 0) continue;
                ByteBuffer ob = c.getOutputBuffer(idx);
                if (ob != null && info.size > 0) {
                    int len = info.size + 4;
                    if (buf.length < len) buf = new byte[len + 65536];
                    buf[0] = (byte) (info.flags >> 24); buf[1] = (byte) (info.flags >> 16);
                    buf[2] = (byte) (info.flags >> 8); buf[3] = (byte) info.flags;
                    ob.position(info.offset);
                    ob.get(buf, 4, info.size);
                    send(Proto.VIDEO, info.presentationTimeUs, buf, len);
                }
                c.releaseOutputBuffer(idx, false);
            }
        } catch (IOException e) {
            if (active) main.post(() -> stopCast("Связь с телевизором прервалась"));
        } catch (IllegalStateException ignored) {
            // кодер остановлен при повороте экрана
        }
    }

    private void releaseEncoder() {
        encRunning = false;
        if (encThread != null && encThread != Thread.currentThread()) {
            try { encThread.join(1500); } catch (InterruptedException ignored) {}
        }
        encThread = null;
        if (display != null) display.setSurface(null);
        if (codec != null) {
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
            codec = null;
        }
        if (inputSurface != null) { inputSurface.release(); inputSurface = null; }
    }

    private void watchRotation() {
        DisplayManager dm = getSystemService(DisplayManager.class);
        rotationListener = new DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int id) {}
            @Override public void onDisplayRemoved(int id) {}
            @Override public void onDisplayChanged(int id) {
                if (id != Display.DEFAULT_DISPLAY || !active) return;
                boolean wasPortrait = curPortrait;
                if (!computeSize() && wasPortrait == curPortrait) return;
                releaseEncoder();
                try { startVideo(); }
                catch (Exception e) { main.post(() -> stopCast("Ошибка после поворота экрана")); }
            }
        };
        dm.registerDisplayListener(rotationListener, wh);
    }

    // ---------- Звук (Android 10+) ----------

    private void startAudio() {
        if (Build.VERSION.SDK_INT < 29) return;
        audioThread = new Thread(this::audioLoop, "cast-audio");
        audioThread.start();
    }

    @android.annotation.SuppressLint("MissingPermission")
    private void audioLoop() {
        if (Build.VERSION.SDK_INT < 29) return;
        AudioRecord rec = null;
        try {
            AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
            int rate = 48000;
            AudioFormat fmt = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build();
            int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(Math.max(min * 2, 19200))
                    .setAudioPlaybackCaptureConfig(cfg).build();
            rec.startRecording();
            ByteBuffer b = ByteBuffer.allocate(8);
            b.putInt(rate).putInt(2);
            send(Proto.AUDIO_FORMAT, 0, b.array(), 8);
            byte[] chunk = new byte[3840]; // 20 мс
            while (active) {
                int n = rec.read(chunk, 0, chunk.length);
                if (n > 0) send(Proto.AUDIO, System.nanoTime() / 1000, chunk, n);
                else if (n < 0) break;
            }
        } catch (IOException e) {
            if (active) main.post(() -> stopCast("Связь с телевизором прервалась"));
        } catch (Exception ignored) {
            // звук недоступен — видео продолжает идти
        } finally {
            if (rec != null) { try { rec.stop(); } catch (Exception ignored) {} rec.release(); }
        }
    }

    // ---------- Сеть и состояние ----------

    private void send(int type, long pts, byte[] data, int len) throws IOException {
        DataOutputStream o = out;
        if (o == null) throw new IOException("closed");
        synchronized (this) {
            o.writeByte(type);
            o.writeInt(len);
            o.writeLong(pts);
            o.write(data, 0, len);
            o.flush();
        }
    }

    private void stopCast(String error) {
        boolean was = active;
        active = false;
        running = false;
        encRunning = false;
        try { if (socket != null) socket.close(); } catch (IOException ignored) {}
        socket = null;
        out = null;
        final Handler h = wh;
        final HandlerThread t = worker;
        final DisplayManager.DisplayListener rl = rotationListener;
        rotationListener = null;
        wh = null;
        worker = null;
        Runnable cleanup = () -> {
            if (rl != null) getSystemService(DisplayManager.class).unregisterDisplayListener(rl);
            releaseEncoder();
            if (display != null) { display.release(); display = null; }
            if (projection != null) { try { projection.stop(); } catch (Exception ignored) {} projection = null; }
            if (t != null) t.quitSafely();
        };
        if (h != null) h.post(cleanup); else cleanup.run();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        wifiLock = null;
        setStatus(error != null ? error : (was ? "Трансляция остановлена" : status));
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void setStatus(String s) {
        status = s;
        Runnable r = onChange;
        if (r != null) main.post(r);
    }

    private Notification notification(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("cast", "Трансляция экрана", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, CastService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, "cast")
                .setSmallIcon(R.drawable.ic_cast)
                .setContentTitle("FreasyCast")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Остановить", stop).build())
                .build();
    }

    private void updateNotification(String text) {
        getSystemService(NotificationManager.class).notify(NOTIF_ID, notification(text));
    }

    @Override public void onDestroy() {
        if (active) stopCast(null);
        super.onDestroy();
    }
}
