package io.github.baldykovtema.freasycast;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.util.Log;

import com.dd.plist.BinaryPropertyListWriter;
import com.dd.plist.NSDictionary;
import com.dd.plist.PropertyListParser;
import com.github.serezhka.jap2lib.AirPlay;
import com.github.serezhka.jap2lib.rtsp.AudioStreamInfo;
import com.github.serezhka.jap2lib.rtsp.MediaStreamInfo;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Приёмник AirPlay: телевизор появляется в «Повторе экрана» на iPhone, iPad и Mac.
 * Рукопожатие (pair-setup, pair-verify, FairPlay) и расшифровку делает java-airplay-lib (MIT).
 */
final class AirPlayServer {
    private static final String TAG = "FreasyAirPlay";
    private static final int PORT = 7000;
    private static final String FEATURES = "0x5A7FFFF7,0x1E";
    private static final String SRCVERS = "220.68";

    /** Экран телевизора, на котором показывается картинка. */
    interface Screen {
        void claim(ReceiverActivity.Owner owner, String who);
        void release(ReceiverActivity.Owner owner);
        ReceiverActivity.Decoder openVideo(ReceiverActivity.Owner owner, int w, int h) throws Exception;
    }

    private final Context ctx;
    private final Screen screen;
    private final String name;
    private volatile boolean running;
    private ServerSocket server;
    private NsdManager nsd;
    private final List<NsdManager.RegistrationListener> regs = new ArrayList<>();
    private final List<Connection> connections = new ArrayList<>();
    private String deviceId;

    AirPlayServer(Context ctx, Screen screen, String name) {
        this.ctx = ctx.getApplicationContext();
        this.screen = screen;
        this.name = name;
    }

    void start() {
        running = true;
        SharedPreferences p = ctx.getSharedPreferences("airplay", Context.MODE_PRIVATE);
        deviceId = p.getString("deviceid", null);
        if (deviceId == null) {
            byte[] b = new byte[6];
            new SecureRandom().nextBytes(b);
            b[0] = (byte) ((b[0] & 0xfc) | 0x02); // локально назначенный адрес
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) sb.append(i > 0 ? ":" : "").append(String.format(Locale.US, "%02X", b[i]));
            deviceId = sb.toString();
            p.edit().putString("deviceid", deviceId).apply();
        }
        new Thread(this::acceptLoop, "airplay-accept").start();
    }

    void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        if (nsd != null) for (NsdManager.RegistrationListener l : regs) {
            try { nsd.unregisterService(l); } catch (Exception ignored) {}
        }
        regs.clear();
        synchronized (connections) {
            for (Connection c : connections) c.kick();
            connections.clear();
        }
    }

    private void acceptLoop() {
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            try { ss.bind(new InetSocketAddress(PORT)); }
            catch (IOException e) { ss.bind(new InetSocketAddress(0)); }
            server = ss;
            register(ss.getLocalPort());
            while (running) {
                Socket s = ss.accept();
                Connection c = new Connection(s);
                synchronized (connections) { connections.add(c); }
                new Thread(c, "airplay-rtsp").start();
            }
        } catch (IOException e) {
            if (running) Log.w(TAG, "server stopped", e);
        }
    }

    // ---------- Bonjour ----------

    private void register(int port) {
        nsd = ctx.getSystemService(NsdManager.class);
        String pk = "b07727d6f6cd6e08b58ede525ec3cdeaa252ad9f683feb212ef8a205246554e7";

        NsdServiceInfo airplay = new NsdServiceInfo();
        airplay.setServiceName(name);
        airplay.setServiceType("_airplay._tcp");
        airplay.setPort(port);
        airplay.setAttribute("deviceid", deviceId);
        airplay.setAttribute("features", FEATURES);
        airplay.setAttribute("flags", "0x4");
        airplay.setAttribute("model", "AppleTV2,1");
        airplay.setAttribute("pk", pk);
        airplay.setAttribute("pi", "2e388006-13ba-4041-9a67-25dd4a43d536");
        airplay.setAttribute("srcvers", SRCVERS);
        airplay.setAttribute("vv", "2");

        NsdServiceInfo raop = new NsdServiceInfo();
        raop.setServiceName(deviceId.replace(":", "") + "@" + name);
        raop.setServiceType("_raop._tcp");
        raop.setPort(port);
        String[][] txt = {{"ch", "2"}, {"cn", "0,1,2,3"}, {"da", "true"}, {"et", "0,3,5"}, {"vv", "2"},
                {"ft", FEATURES}, {"am", "AppleTV2,1"}, {"md", "0,1,2"}, {"rhd", "5.6.0.0"}, {"pw", "false"},
                {"sr", "44100"}, {"ss", "16"}, {"sv", "false"}, {"tp", "UDP"}, {"txtvers", "1"}, {"sf", "0x4"},
                {"vs", SRCVERS}, {"vn", "65537"}, {"pk", pk}};
        for (String[] kv : txt) raop.setAttribute(kv[0], kv[1]);

        for (NsdServiceInfo si : new NsdServiceInfo[]{airplay, raop}) {
            NsdManager.RegistrationListener l = new NsdManager.RegistrationListener() {
                @Override public void onRegistrationFailed(NsdServiceInfo s, int code) { Log.w(TAG, "mdns failed " + code); }
                @Override public void onUnregistrationFailed(NsdServiceInfo s, int code) {}
                @Override public void onServiceRegistered(NsdServiceInfo s) {}
                @Override public void onServiceUnregistered(NsdServiceInfo s) {}
            };
            try { nsd.registerService(si, NsdManager.PROTOCOL_DNS_SD, l); regs.add(l); }
            catch (Exception e) { Log.w(TAG, "mdns", e); }
        }
    }

    // ---------- RTSP-соединение с iPhone ----------

    private final class Connection implements Runnable, ReceiverActivity.Owner {
        private final Socket socket;
        private final AirPlay airPlay = new AirPlay();
        private volatile boolean closed;
        private MirrorReceiver mirror;
        private AudioReceiver audio;
        private boolean claimed;
        private String who = "iPhone";
        private float volume = 1f;

        Connection(Socket s) { socket = s; }

        @Override public void kick() {
            closed = true;
            try { socket.close(); } catch (IOException ignored) {}
            stopMirror();
            stopAudio();
        }

        @Override public void run() {
            try {
                socket.setTcpNoDelay(true);
                InputStream in = new BufferedInputStream(socket.getInputStream());
                OutputStream out = socket.getOutputStream();
                while (!closed) {
                    String line = readLine(in);
                    if (line == null) break;
                    if (line.isEmpty()) continue;
                    String[] rl = line.split(" ");
                    if (rl.length < 3) break;
                    String method = rl[0], uri = rl[1], proto = rl[2];
                    Map<String, String> h = new HashMap<>();
                    for (String l; (l = readLine(in)) != null && !l.isEmpty(); ) {
                        int c = l.indexOf(':');
                        if (c > 0) h.put(l.substring(0, c).trim().toLowerCase(Locale.US), l.substring(c + 1).trim());
                    }
                    int len = 0;
                    try { len = Integer.parseInt(h.getOrDefault("content-length", "0")); } catch (NumberFormatException ignored) {}
                    if (len < 0 || len > 4 * 1024 * 1024) break;
                    byte[] body = new byte[len];
                    new DataInputStream(in).readFully(body);
                    if (h.containsKey("x-apple-device-id") || h.containsKey("user-agent")) {
                        String ua = h.get("user-agent");
                        if (ua != null && ua.toLowerCase(Locale.US).contains("ipad")) who = "iPad";
                    }
                    Response r = handle(method, uri, h, body);
                    StringBuilder sb = new StringBuilder();
                    sb.append(proto.startsWith("HTTP") ? proto : "RTSP/1.0").append(' ').append(r.status).append("\r\n");
                    String cseq = h.get("cseq");
                    if (cseq != null) sb.append("CSeq: ").append(cseq).append("\r\n");
                    sb.append("Server: AirTunes/").append(SRCVERS).append("\r\n");
                    for (Map.Entry<String, String> e : r.headers.entrySet())
                        sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
                    sb.append("Content-Length: ").append(r.body.length).append("\r\n\r\n");
                    out.write(sb.toString().getBytes(StandardCharsets.US_ASCII));
                    out.write(r.body);
                    out.flush();
                }
            } catch (Exception e) {
                if (!closed) Log.i(TAG, "connection ended: " + e);
            } finally {
                closed = true;
                stopMirror();
                stopAudio();
                try { socket.close(); } catch (IOException ignored) {}
                synchronized (connections) { connections.remove(this); }
                if (claimed) screen.release(this);
            }
        }

        private Response handle(String method, String uri, Map<String, String> h, byte[] body) throws Exception {
            Response r = new Response();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            switch (method) {
                case "GET":
                    if (uri.startsWith("/info")) {
                        airPlay.info(bo);
                        NSDictionary d = (NSDictionary) PropertyListParser.parse(bo.toByteArray());
                        d.put("name", name);
                        d.put("deviceID", deviceId);
                        d.put("macAddress", deviceId);
                        bo.reset();
                        BinaryPropertyListWriter.write(bo, d);
                        r.binaryPlist(bo);
                    }
                    break;
                case "POST":
                    if (uri.equals("/pair-setup")) {
                        airPlay.pairSetup(bo);
                        r.octets(bo);
                    } else if (uri.equals("/pair-verify")) {
                        airPlay.pairVerify(new ByteArrayInputStream(body), bo);
                        r.octets(bo);
                    } else if (uri.equals("/fp-setup")) {
                        airPlay.fairPlaySetup(new ByteArrayInputStream(body), bo);
                        r.octets(bo);
                    }
                    break; // /feedback, /audioMode и прочее — просто 200 OK
                case "OPTIONS":
                    r.headers.put("Public", "SETUP, RECORD, PAUSE, FLUSH, TEARDOWN, OPTIONS, GET_PARAMETER, SET_PARAMETER, POST, GET");
                    break;
                case "SETUP":
                    setup(body, bo, r);
                    break;
                case "GET_PARAMETER":
                    r.body = "volume: 0.000000\r\n".getBytes(StandardCharsets.US_ASCII);
                    r.headers.put("Content-Type", "text/parameters");
                    break;
                case "SET_PARAMETER":
                    String ct = h.get("content-type");
                    if (ct != null && ct.startsWith("text/parameters")) {
                        String s = new String(body, StandardCharsets.US_ASCII).trim();
                        if (s.startsWith("volume:")) {
                            try {
                                float db = Float.parseFloat(s.substring(7).trim());
                                volume = db <= -30f ? 0f : Math.max(0f, Math.min(1f, (db + 30f) / 30f));
                                AudioReceiver a = audio;
                                if (a != null) a.setVolume(volume);
                            } catch (NumberFormatException ignored) {}
                        }
                    }
                    break;
                case "RECORD":
                    r.headers.put("Audio-Latency", "11025");
                    r.headers.put("Audio-Jack-Status", "connected; type=analog");
                    break;
                case "TEARDOWN":
                    MediaStreamInfo info = null;
                    if (body.length > 0) {
                        try { info = airPlay.rtspGetMediaStreamInfo(new ByteArrayInputStream(body)); } catch (Exception ignored) {}
                    }
                    if (info == null || info.getStreamType() == MediaStreamInfo.StreamType.VIDEO) stopMirror();
                    if (info == null || info.getStreamType() == MediaStreamInfo.StreamType.AUDIO) stopAudio();
                    if (mirror == null && audio == null && claimed) { claimed = false; screen.release(this); }
                    break;
                default:
                    break; // FLUSH и прочее
            }
            return r;
        }

        private void setup(byte[] body, ByteArrayOutputStream bo, Response r) throws Exception {
            MediaStreamInfo info = airPlay.rtspGetMediaStreamInfo(new ByteArrayInputStream(body));
            if (info == null) {
                airPlay.rtspSetupEncryption(new ByteArrayInputStream(body));
                if (!claimed) { claimed = true; screen.claim(this, who); }
                return;
            }
            if (info.getStreamType() == MediaStreamInfo.StreamType.VIDEO) {
                stopMirror();
                mirror = new MirrorReceiver(this);
                airPlay.rtspSetupVideo(bo, mirror.port(), socket.getLocalPort(), 7011);
                mirror.start();
            } else {
                stopAudio();
                AudioStreamInfo ai = (AudioStreamInfo) info;
                audio = new AudioReceiver(this, ai);
                audio.setVolume(volume);
                airPlay.rtspSetupAudio(bo, audio.dataPort(), audio.controlPort());
                audio.start();
            }
            r.binaryPlist(bo);
        }

        void stopMirror() {
            MirrorReceiver m = mirror;
            mirror = null;
            if (m != null) m.close();
        }

        void stopAudio() {
            AudioReceiver a = audio;
            audio = null;
            if (a != null) a.close();
        }
    }

    private static final class Response {
        String status = "200 OK";
        final Map<String, String> headers = new HashMap<>();
        byte[] body = new byte[0];

        void binaryPlist(ByteArrayOutputStream bo) {
            body = bo.toByteArray();
            if (body.length > 0) headers.put("Content-Type", "application/x-apple-binary-plist");
        }

        void octets(ByteArrayOutputStream bo) {
            body = bo.toByteArray();
            if (body.length > 0) headers.put("Content-Type", "application/octet-stream");
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > 8192) throw new IOException("line too long");
        }
        if (c == -1 && b.size() == 0) return null;
        return b.toString("UTF-8");
    }

    // ---------- Видео (TCP, H.264) ----------

    private final class MirrorReceiver implements Runnable {
        private final Connection conn;
        private final ServerSocket ss;
        private volatile boolean closed;
        private volatile Socket sock;
        private ReceiverActivity.Decoder decoder;

        MirrorReceiver(Connection conn) throws IOException {
            this.conn = conn;
            ss = new ServerSocket(0);
        }

        int port() { return ss.getLocalPort(); }

        void start() { new Thread(this, "airplay-video").start(); }

        void close() {
            closed = true;
            try { ss.close(); } catch (IOException ignored) {}
            try { Socket s = sock; if (s != null) s.close(); } catch (IOException ignored) {}
        }

        @Override public void run() {
            try {
                Socket s = ss.accept();
                sock = s;
                ss.close();
                s.setReceiveBufferSize(1024 * 1024);
                DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 256 * 1024));
                byte[] header = new byte[128];
                while (!closed) {
                    in.readFully(header);
                    ByteBuffer hb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
                    int size = hb.getInt(0);
                    int type = hb.getShort(4) & 0xff;
                    if (size < 0 || size > 16 * 1024 * 1024) throw new IOException("bad packet");
                    byte[] payload = new byte[size];
                    in.readFully(payload);
                    if (type == 0) {
                        if (decoder == null) continue;
                        conn.airPlay.decryptVideo(payload);
                        if (toAnnexB(payload)) decoder.feed(payload, 0, payload.length, System.nanoTime() / 1000, 0);
                    } else if (type == 1) {
                        int w = Math.round(hb.getFloat(56)), h = Math.round(hb.getFloat(60));
                        if (w <= 0 || h <= 0) { w = 1920; h = 1080; }
                        byte[] csd = spsPps(payload);
                        if (csd == null) continue;
                        if (decoder != null) decoder.release();
                        decoder = screen.openVideo(conn, w, h);
                        decoder.feed(csd, 0, csd.length, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG);
                    }
                }
            } catch (Exception e) {
                if (!closed) Log.i(TAG, "video ended: " + e);
            } finally {
                if (decoder != null) decoder.release();
                decoder = null;
                try { Socket s = sock; if (s != null) s.close(); } catch (IOException ignored) {}
            }
        }
    }

    /** Длины NAL-блоков (4 байта) заменяет на стартовые коды 00 00 00 01. */
    private static boolean toAnnexB(byte[] p) {
        int i = 0;
        while (i + 4 <= p.length) {
            int n = ((p[i] & 0xff) << 24) | ((p[i + 1] & 0xff) << 16) | ((p[i + 2] & 0xff) << 8) | (p[i + 3] & 0xff);
            if (n <= 0 || i + 4 + n > p.length) return false;
            p[i] = 0; p[i + 1] = 0; p[i + 2] = 0; p[i + 3] = 1;
            i += 4 + n;
        }
        return i == p.length;
    }

    /** SPS и PPS из записи avcC в виде Annex B. */
    private static byte[] spsPps(byte[] p) {
        try {
            ByteBuffer b = ByteBuffer.wrap(p);
            b.position(6);
            int spsLen = b.getShort() & 0xffff;
            byte[] sps = new byte[spsLen];
            b.get(sps);
            b.get(); // число PPS
            int ppsLen = b.getShort() & 0xffff;
            byte[] pps = new byte[ppsLen];
            b.get(pps);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(new byte[]{0, 0, 0, 1});
            o.write(sps);
            o.write(new byte[]{0, 0, 0, 1});
            o.write(pps);
            return o.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- Звук (UDP, AAC-ELD) ----------

    private static final class AudioReceiver implements Runnable {
        private final Connection conn;
        private final DatagramSocket data, control;
        private final boolean eld, lc;
        private volatile boolean closed;
        private volatile float volume = 1f;
        private MediaCodec codec;
        private AudioTrack track;

        AudioReceiver(Connection conn, AudioStreamInfo info) throws IOException {
            this.conn = conn;
            data = new DatagramSocket(0);
            control = new DatagramSocket(0);
            AudioStreamInfo.CompressionType ct = info.getCompressionType();
            eld = ct == null || ct == AudioStreamInfo.CompressionType.AAC_ELD;
            lc = ct == AudioStreamInfo.CompressionType.AAC;
        }

        int dataPort() { return data.getLocalPort(); }
        int controlPort() { return control.getLocalPort(); }

        void setVolume(float v) {
            volume = v;
            AudioTrack t = track;
            if (t != null) try { t.setVolume(v); } catch (Exception ignored) {}
        }

        void start() {
            new Thread(this, "airplay-audio").start();
            new Thread(() -> { // повторы пакетов не нужны: просто читаем и выбрасываем
                byte[] b = new byte[2048];
                DatagramPacket p = new DatagramPacket(b, b.length);
                while (!closed) try { control.receive(p); } catch (IOException e) { break; }
            }, "airplay-audio-ctl").start();
        }

        void close() {
            closed = true;
            data.close();
            control.close();
        }

        @Override public void run() {
            try {
                if (eld || lc) {
                    MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, 2);
                    // AudioSpecificConfig: AAC-ELD 44,1 кГц стерео, 480 отсчётов (как в RPiPlay/UxPlay)
                    byte[] asc = eld ? new byte[]{(byte) 0xF8, (byte) 0xE8, 0x50, 0x00} : new byte[]{0x12, 0x10};
                    f.setByteBuffer("csd-0", ByteBuffer.wrap(asc));
                    f.setInteger(MediaFormat.KEY_AAC_PROFILE, eld ? MediaCodecInfo.CodecProfileLevel.AACObjectELD
                            : MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                    f.setInteger(MediaFormat.KEY_IS_ADTS, 0);
                    codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
                    codec.configure(f, null, null, 0);
                    codec.start();
                }
                byte[] buf = new byte[4096];
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                int last = -1;
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                while (!closed) {
                    data.receive(p);
                    int n = p.getLength();
                    if (n <= 12 || codec == null) continue;
                    int seq = ((buf[2] & 0xff) << 8) | (buf[3] & 0xff);
                    if (last >= 0) {
                        int d = (seq - last) & 0xffff;
                        if (d == 0 || d >= 0x8000) continue; // старый или повторный пакет
                    }
                    last = seq;
                    int len = n - 12;
                    byte[] enc = new byte[len];
                    System.arraycopy(buf, 12, enc, 0, len);
                    conn.airPlay.decryptAudio(enc, len);
                    int idx = codec.dequeueInputBuffer(10_000);
                    if (idx >= 0) {
                        ByteBuffer ib = codec.getInputBuffer(idx);
                        ib.clear();
                        ib.put(enc, 0, Math.min(len, ib.remaining()));
                        codec.queueInputBuffer(idx, 0, Math.min(len, ib.capacity()), System.nanoTime() / 1000, 0);
                    }
                    drainAudio(info);
                }
            } catch (Exception e) {
                if (!closed) Log.i(TAG, "audio ended: " + e);
            } finally {
                if (codec != null) { try { codec.stop(); } catch (Exception ignored) {} codec.release(); }
                if (track != null) { try { track.stop(); } catch (Exception ignored) {} track.release(); }
                data.close();
                control.close();
            }
        }

        private void drainAudio(MediaCodec.BufferInfo info) {
            while (true) {
                int idx = codec.dequeueOutputBuffer(info, 0);
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    makeTrack(of.getInteger(MediaFormat.KEY_SAMPLE_RATE), of.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                    continue;
                }
                if (idx < 0) return;
                ByteBuffer ob = codec.getOutputBuffer(idx);
                if (ob != null && info.size > 0) {
                    if (track == null) makeTrack(44100, 2);
                    ob.position(info.offset);
                    ob.limit(info.offset + info.size);
                    track.write(ob, info.size, AudioTrack.WRITE_NON_BLOCKING);
                }
                codec.releaseOutputBuffer(idx, false);
            }
        }

        private void makeTrack(int rate, int ch) {
            if (track != null) { try { track.stop(); } catch (Exception ignored) {} track.release(); }
            int mask = ch == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
            int min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate).setChannelMask(mask).build())
                    .setBufferSizeInBytes(Math.max(min * 2, rate * ch * 2 / 4)) // ~250 мс
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            track.setVolume(volume);
            track.play();
        }
    }
}
