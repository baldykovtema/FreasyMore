package io.github.baldykovtema.freasycast;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

/** Протокол FreasyCast: телефон подключается к телевизору по TCP и шлёт сообщения
 *  [тип:1 байт][длина:4][время мкс:8][данные]. */
final class Proto {
    static final String SERVICE_TYPE = "_freasycast._tcp";
    static final String MAGIC = "FCAST1";
    static final int PORT = 47800;
    static final String SITE = "baldykovtema.github.io/FreasyCast";

    static final int VIDEO_FORMAT = 1; // int ширина, int высота
    static final int VIDEO = 2;        // int флаги MediaCodec + H.264
    static final int AUDIO_FORMAT = 3; // int частота, int каналы
    static final int AUDIO = 4;        // PCM 16 бит

    static final int MAX_MESSAGE = 16 * 1024 * 1024;

    private Proto() {}

    static String localIp() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {}
        return null;
    }
}
