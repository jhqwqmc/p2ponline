package cn.gtemc.p2ponline.client;

import cn.gtemc.p2ponline.net.NodeDirectory;
import org.apache.logging.log4j.LogManager;

import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class WorldRooms {
    static final RoomPanel.Session SESSION = new RoomPanel.Session();
    private static final Lifecycle WORLD = new Lifecycle(SESSION, Announcement::new);

    private WorldRooms() {
    }

    // Joins can finish after the player leaves the menu
    public static void tickJoin() {
        String state = SESSION.state();
        NodeDirectory.clientTick("STARTING".equals(state) || "JOINING".equals(state));
        SESSION.tickJoin();
    }

    public static boolean observe(Object server, int reportedPort) {
        return WORLD.observe(server, reportedPort);
    }

    public static boolean observe(Object server, int reportedPort, Object currentScreen) {
        return WORLD.observe(server, reportedPort, currentScreen);
    }

    public static boolean connected() {
        return WORLD.connected();
    }

    static boolean open() {
        return WORLD.open();
    }

    static boolean discovering() {
        return WORLD.discovering();
    }

    static boolean discoveryFailed() {
        return WORLD.discoveryFailed();
    }

    static void reopen() {
        WORLD.reopen();
    }

    interface Discovery {
        int FAILED = -1;

        int found();

        void cancel();
    }

    static final class Lifecycle {
        private final RoomPanel.Session session;
        private final Supplier<Discovery> listen;
        private Object current;
        private int port;
        private boolean autoHost;
        private boolean pendingPrompt;
        private Discovery discovery;

        Lifecycle(RoomPanel.Session session, Supplier<Discovery> listen) {
            this.session = session;
            this.listen = listen;
        }

        private static boolean valid(int port) {
            return port >= 1024 && port <= 65535;
        }

        boolean observe(Object server, int reportedPort) {
            // Opening P2P again lets the player restart a failed LAN listener
            if (server != null && discoveryFailed()) {
                stopListening();
            }
            return observe(server, reportedPort, null);
        }

        boolean observe(Object server, int reportedPort, Object currentScreen) {
            // The same server can reopen LAN on a new port between ticks
            boolean changed = server != current || (port != 0 && valid(reportedPort) && port != reportedPort);
            if (changed) {
                if (session.hosting) {
                    session.close();
                }
                stopListening();
                current = server;
                port = 0;
                // Older versions may report the port several ticks later
                autoHost = server != null && session.settings.autoHost();
                pendingPrompt = autoHost;
            }
            if (server == null) return false;
            if (!open()) {
                resolvePort(reportedPort);
            }

            // The prompt stays pending while World Options or the pause menu is open
            if (!pendingPrompt) return false;
            if (currentScreen instanceof MenuView || !session.settings.autoHost() || open() && !session.hosting) {
                pendingPrompt = false;
                return false;
            }
            if (currentScreen != null) return false;
            pendingPrompt = false;
            return true;
        }

        private void resolvePort(int reportedPort) {
            if (!valid(reportedPort)) {
                if (discovery == null) {
                    discovery = listen.get();
                }
                reportedPort = discovery.found();
            }
            if (valid(reportedPort)) {
                stopListening();
                port = reportedPort;
                if (autoHost) {
                    reopen();
                }
            }
        }

        private void stopListening() {
            if (discovery != null) {
                discovery.cancel();
            }
            discovery = null;
        }

        boolean connected() {
            return !session.hosting && "CONNECTED".equals(session.state());
        }

        boolean open() {
            return port != 0;
        }

        boolean discovering() {
            return current != null && port == 0;
        }

        boolean discoveryFailed() {
            return discovery != null && discovery.found() == Discovery.FAILED;
        }

        void reopen() {
            if (open()) {
                session.open(port, null);
            }
        }
    }

    // Old clients only expose the port in LAN announcements
    private static final class Announcement implements Runnable, Discovery {
        private static final Pattern PORT = Pattern.compile("\\[AD](\\d{4,5})\\[/AD]$");
        private final Thread worker;
        private volatile int found;
        private volatile boolean cancelled;

        Announcement() {
            worker = new Thread(this, "p2ponline-lan-discovery");
            worker.setDaemon(true);
            worker.start();
        }

        @Override
        public int found() {
            return found;
        }

        @Override
        public void cancel() {
            cancelled = true;
            worker.interrupt();
        }

        @Override
        public void run() {
            try (MulticastSocket socket = new MulticastSocket(null)) {
                socket.setReuseAddress(true);
                socket.bind(new InetSocketAddress(4445));
                socket.setSoTimeout(1000);
                socket.joinGroup(InetAddress.getByName("224.0.2.60"));
                byte[] bytes = new byte[2048];
                int candidate = 0;
                while (!cancelled) {
                    DatagramPacket packet = new DatagramPacket(bytes, bytes.length);
                    try {
                        socket.receive(packet);
                    } catch (SocketTimeoutException idle) {
                        continue;
                    }
                    if (NetworkInterface.getByInetAddress(packet.getAddress()) == null) continue;
                    Matcher match = PORT.matcher(new String(bytes, 0, packet.getLength(), StandardCharsets.UTF_8));
                    if (!match.find()) continue;
                    int next = Integer.parseInt(match.group(1));
                    if (!Lifecycle.valid(next)) continue;
                    if (candidate == next) {
                        found = next;
                        return;
                    }
                    candidate = next;
                }
            } catch (IOException | SecurityException e) {
                if (!cancelled) {
                    found = FAILED;
                    LogManager.getLogger("p2ponline").warn("Could not listen for LAN worlds", e);
                }
            }
        }
    }
}
