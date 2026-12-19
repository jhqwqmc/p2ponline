package cn.gtemc.p2ponline.client;

import cn.gtemc.p2ponline.net.Room;
import org.apache.logging.log4j.LogManager;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;

public final class GuestLog implements Room.Monitor {
    static final GuestLog INSTANCE = new GuestLog(
            GuestLog.class.getResource("/p2ponline.address.mixins.json") == null,
            line -> LogManager.getLogger("p2ponline").info(line));

    private final ConcurrentMap<String, Bridge> bridges = new ConcurrentHashMap<>();
    private final boolean legacy;
    private final Consumer<String> logger;
    private volatile ClientSettings.Level level = ClientSettings.Level.OFF;

    GuestLog(boolean legacy, Consumer<String> logger) {
        this.legacy = legacy;
        this.logger = logger;
    }

    // The connection itself must keep its loopback address
    public static String format(boolean logIps, String original) {
        return INSTANCE.lookup(logIps, original);
    }

    private static String numeric(InetSocketAddress endpoint) {
        InetAddress ip = endpoint.getAddress();
        String host = ip.getHostAddress();
        if (ip instanceof Inet6Address) {
            host = "[" + host + "]";
        }
        return "/" + host + ":" + endpoint.getPort();
    }

    void level(ClientSettings.Level value) {
        level = value;
    }

    @Override
    public boolean detailed() {
        return level == ClientSettings.Level.DEBUG;
    }

    @Override
    public void log(String line) {
        if (level != ClientSettings.Level.OFF) {
            logger.accept("[p2ponline] " + line);
        }
    }

    @Override
    public Room.Guest open(InetSocketAddress local) {
        Bridge bridge = new Bridge(local);
        bridges.put(bridge.key, bridge);
        return bridge;
    }

    String lookup(boolean logIps, String original) {
        if (!logIps || original == null) return original;
        Bridge bridge = bridges.get(original);
        return bridge == null ? original : bridge.display();
    }

    private final class Bridge implements Room.Guest {
        final String key;
        final int port;
        private String address;
        private boolean visible = legacy;

        Bridge(InetSocketAddress local) {
            port = local.getPort();
            key = numeric(local);
        }

        synchronized String display() {
            if (bridges.get(key) != this) return key;
            visible = true;
            return address == null ? unavailable() : address;
        }

        private String unavailable() {
            return "P2P relay (IP unavailable, bridge #" + port + ")";
        }

        @Override
        public synchronized void route(InetSocketAddress source) {
            if (bridges.get(key) != this) return;
            address = source == null ? null : numeric(source);
            // Newer clients log route changes only after vanilla requests an unredacted address
            if (visible) {
                String endpoint = address == null ? "relay (IP unavailable)" : "UDP " + address;
                log("bridge #" + port + " -> " + endpoint);
            }
        }

        @Override
        public synchronized void close() {
            bridges.remove(key, this);
        }
    }
}
