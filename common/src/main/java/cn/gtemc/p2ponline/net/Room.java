package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

public final class Room implements AutoCloseable {
    public static final int CODE_LENGTH = 16;
    private static final AtomicLong CONNECTIONS = new AtomicLong();
    private static final byte PING = 1;
    private static final byte PONG = 2;
    private static final byte OPEN = 3;
    private static final byte OPENED = 4;
    private static final byte DATA = 5;
    private static final byte BYE = 6;
    private static final byte CANDIDATES = 7;
    private static final byte[] EMPTY = new byte[0];
    private static final long PEER_TIMEOUT = 30000;
    private static final long JOIN_TIMEOUT = 120000;
    private static final long UNREACHABLE_TIMEOUT = 18000;
    private static final long DIRECT_TTL = 3500;
    private static final int MAX_PEERS = 16;
    private final boolean host;
    private final boolean managed;
    private final Predicate<InetAddress> accepts;
    private final Monitor monitor;
    private final Routes routes;
    private final String roomCode;
    private final CountDownLatch finished = new CountDownLatch(1);
    // The room thread owns the peer map
    private final Map<Long, Peer> peers = new LinkedHashMap<>();
    private final Set<Long> disconnects = ConcurrentHashMap.newKeySet();
    private final ArrayBlockingQueue<byte[]> replies = new ArrayBlockingQueue<>(8);
    private Routes mailbox;
    private RoomCode lookup;
    private volatile RoomSignals signals;
    private volatile List<Visitor> visitors = Collections.emptyList();
    private volatile Visitor currentConnection;
    private volatile String state = "STARTING";
    private volatile String code = "";
    private volatile int port;
    private volatile int direct;
    private volatile int relayed;
    private volatile Invite invite;
    private volatile boolean cancelled;
    private volatile boolean worldGone;
    private volatile boolean paused;
    private volatile boolean relayOnly;
    private KeyPair identity, guestKey;
    private byte[] localId;
    private byte[] hello;
    private ServerSocket listener; // Accepts one loopback connection from the guest game
    private Socket pending;
    private long started;
    private int pendingRelays;
    private long lastRelayProgress;
    private long lastTry;

    Room(int port, Invite invite, Routes.Network network, String shortCode, boolean relayOnly, Monitor monitor) {
        host = invite == null && shortCode == null;
        this.relayOnly = relayOnly;
        this.monitor = monitor;
        roomCode = host ? RoomCode.generate() : shortCode;
        if (host && (port < 1024 || port > 65535)) {
            throw new IllegalArgumentException();
        }
        this.port = port;
        this.invite = invite;
        managed = network.managed;
        accepts = network.accepts;
        routes = new Routes(network);
        Routes.worker("room", this::run);
    }

    public static Room host(int port, boolean relayOnly, Monitor monitor) {
        return new Room(port, null, Routes.Network.production(), null, relayOnly, monitor);
    }

    public static Room join(String code, boolean relayOnly, Monitor monitor) {
        return join(code, Routes.Network.production(), relayOnly, monitor);
    }

    static Room join(String code, Routes.Network network, boolean relayOnly, Monitor monitor) {
        if (RoomCode.valid(code)) {
            return new Room(0, null, network, code, relayOnly, monitor);
        }
        return new Room(0, Invite.parse(code, network.accepts), network, null, relayOnly, monitor);
    }

    private static long now() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    }

    private static void closeQuietly(java.io.Closeable item) {
        if (item == null) return;
        try {
            item.close();
        } catch (IOException ignored) {
            // Other sockets still need cleanup
        }
    }

    public String state() {
        return state;
    }

    public String code() {
        return host && "HOSTING".equals(state) ? roomCode : code;
    }

    public String invitation() {
        return host && "HOSTING".equals(state) ? code : "";
    }

    public int port() {
        return port;
    }

    public int directCount() {
        return direct;
    }

    public int relayedCount() {
        return relayed;
    }

    public List<Visitor> visitors() {
        return visitors;
    }

    // Guests see their own link only while connected
    public Visitor connection() {
        return "CONNECTED".equals(state) ? currentConnection : null;
    }

    public boolean paused() {
        return paused;
    }

    public void pause(boolean value) {
        if (host) {
            paused = value;
        }
    }

    public void relayOnly(boolean value) {
        relayOnly = value;
    }

    public void disconnect(long id) {
        for (Visitor visitor : visitors) {
            if (visitor.id == id) {
                disconnects.add(id);
                return;
            }
        }
    }

    public int signalCount() {
        RoomSignals active = signals;
        return routes.signalCount() + (active == null ? 0 : active.count());
    }

    public int relayCount() {
        return routes.count();
    }

    public boolean stunAvailable() {
        return routes.candidates().stream().anyMatch(a -> a.getAddress() instanceof Inet4Address);
    }

    public boolean ipv6Available() {
        return routes.candidates().stream().anyMatch(a -> a.getAddress() instanceof Inet6Address);
    }

    public boolean applyReply(String text) {
        if (!host || paused || relayOnly || !"HOSTING".equals(state)) {
            return false;
        }
        try {
            byte[] data = Invite.decode(Invite.REPLY, text);
            Wire.Offer offer = Wire.read(invite, data, null, accepts);
            return !offer.addresses.isEmpty() && replies.offer(data);
        } catch (GeneralSecurityException | IllegalArgumentException rejected) {
            return false;
        }
    }

    private void log(String message) {
        if (monitor != null) {
            monitor.log((host ? "host " : "guest ") + message);
        }
    }

    private void run() {
        boolean interrupted = false;
        try {
            if (host && !LanGame.running(port)) {
                state = "FAILED";
                return;
            }
            identity = IrohRelay.identity();
            localId = IrohRelay.publicId(identity);
            if (roomCode != null) {
                lookup = new RoomCode(roomCode);
            }
            if (host) {
                routes.prefer(-1);
                mailbox = routes.mailbox(lookup.mailbox);
            }
            if (managed && lookup != null) {
                signals = new RoomSignals(lookup.address, localId, host, (slot, from, bytes) ->
                        routes.signal(from, bytes, reply -> signals.reply(slot, from, reply)));
            }
            routes.start(identity, relayOnly, roomCode, signals == null ? Collections.emptyMap() : signals.start());
            if (cancelled) return;
            started = lastRelayProgress = now();
            pendingRelays = routes.pendingAttempts();
            if (host) {
                invite = new Invite(localId, Invite.random(16), routes.candidates());
                code = invite.encode();
                Routes.worker("world", this::watchWorld);
                state = "HOSTING";
            } else {
                if (invite == null) {
                    hello = lookup.query(localId);
                } else {
                    prepareHello();
                }
                state = "JOINING";
            }
            log(state + " relayOnly=" + relayOnly);

            long nextTick = started;
            while (!cancelled && !worldGone) {
                long now = now();
                if (now >= nextTick) {
                    if (!tick(now)) return;
                    nextTick = now + 100;
                }
                byte[] reply = replies.poll();
                Routes.Packet packet = reply == null ? routes.poll(nextTick - now()) :
                        new Routes.Packet(-1, null, reply, null);
                if (packet == null) continue;
                try {
                    receive(packet);
                } catch (GeneralSecurityException | IllegalArgumentException rejected) {
                    // Invalid or unrelated datagram
                }
            }
        } catch (InterruptedException e) {
            cancelled = true;
            interrupted = true;
        } catch (GeneralSecurityException | IOException | RuntimeException error) {
            state = "FAILED";
        } finally {
            interrupted |= Thread.interrupted();
            finished.countDown();
            try {
                for (Peer peer : peers.values()) {
                    peer.close();
                }
                if (signals != null) {
                    signals.close();
                }
                if (mailbox != null) {
                    mailbox.close();
                }
            } finally {
                try {
                    routes.close();
                } finally {
                    closeQuietly(listener);
                    closeQuietly(pending);
                    code = "";
                    direct = relayed = 0;
                    visitors = Collections.emptyList();
                    currentConnection = null;
                    disconnects.clear();
                    if (cancelled || worldGone) {
                        state = "CLOSED";
                    } else if ("HOSTING".equals(state) || "READY".equals(state)
                            || "CONNECTED".equals(state) || "JOINING".equals(state)) {
                        state = "FAILED";
                    }
                    if (interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    log(state);
                }
            }
        }
    }

    private void prepareHello() throws GeneralSecurityException {
        guestKey = Wire.ephemeral();
        hello = Wire.hello(invite, localId, guestKey, routes.candidates());
        if (!routes.candidates().isEmpty()) {
            code = Invite.REPLY + Invite.base64(hello);
        }
        lastTry = 0;
    }

    private void watchWorld() {
        int missed = 0;
        try {
            while (!cancelled) {
                if (finished.await(10, TimeUnit.SECONDS)) return;
                missed = LanGame.running(port) ? 0 : missed + 1;
                if (missed >= 2) {
                    worldGone = true;
                    return;
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean canJoinWithoutRelay() {
        if (relayOnly) return false;
        if ((signals != null && signals.firstAttemptsPending()) || signalCount() > 0) return true;
        // If the invite has no UDP addresses, the guest can send its own in a manual reply
        return invite != null && (!invite.addresses.isEmpty() || !routes.candidates().isEmpty());
    }

    private boolean tick(long now) throws IOException {
        routes.relayOnly(relayOnly);
        if (!host && peers.isEmpty()) {
            long elapsed = now - started;
            int pending = routes.pendingAttempts();
            if (pending != pendingRelays) {
                pendingRelays = pending;
                lastRelayProgress = now;
            }
            // A slow first pass can outlast the join timeout. Retries do not extend it.
            boolean timedOut = elapsed > JOIN_TIMEOUT && now - lastRelayProgress > UNREACHABLE_TIMEOUT;
            if (timedOut || (elapsed > UNREACHABLE_TIMEOUT && pending == 0
                    && routes.count() == 0 && !canJoinWithoutRelay())) {
                state = routes.count() == 0 ? "UNREACHABLE" : "TIMEOUT";
                return false;
            }
            if (lastTry == 0 || now - lastTry >= (elapsed < 4000 ? 600 : 2500)) {
                lastTry = now;
                routes.discover(hello);
                if (signals != null) {
                    signals.send(hello);
                }
                if (invite == null) {
                    routes.relay(-1, lookup.address, hello);
                } else {
                    routes.relay(-1, invite.host, hello);
                    for (InetSocketAddress candidate : invite.addresses) {
                        routes.direct(candidate, hello);
                    }
                }
            }
        }
        if (host && !invite.addresses.equals(routes.candidates())) {
            invite = new Invite(localId, invite.secret, routes.candidates());
            code = invite.encode();
        }
        if (listener != null) {
            try {
                pending = listener.accept();
                listener.close();
                listener = null;
            } catch (SocketTimeoutException waiting) {
                // A short accept timeout keeps heartbeats running while the local game connects
            }
        }
        int d = 0;
        int r = 0;
        List<Visitor> connected = host ? new ArrayList<>() : Collections.emptyList();
        Iterator<Peer> it = peers.values().iterator();
        while (it.hasNext()) {
            Peer peer = it.next();
            boolean removed = host && (disconnects.remove(peer.connection) || paused && peer.stream == null);
            if (peer.stopped || removed
                    || now - peer.lastSeen > PEER_TIMEOUT
                    || (peer.stream == null && now - peer.created > JOIN_TIMEOUT)) {
                boolean stopped = peer.stopped;
                peer.close();
                it.remove();
                if (!host) {
                    state = stopped ? "CLOSED" : "TIMEOUT";
                    return false;
                }
                continue;
            }
            peer.tick(now);
            if (peer.stream != null) {
                if (host) {
                    connected.add(peer.visitor(now));
                } else {
                    currentConnection = peer.visitor(now);
                }
            }
            if (peer.stream != null || !host) {
                if (peer.direct(now)) {
                    d++;
                } else if (peer.region >= 0 && routes.count() > 0) {
                    r++;
                }
            }
        }
        routes.active(!peers.isEmpty());
        if (host) {
            visitors = Collections.unmodifiableList(connected);
        }
        direct = d;
        relayed = r;
        return true;
    }

    private void receive(Routes.Packet p) throws GeneralSecurityException, IOException {
        if (p.source != null && relayOnly) return;
        if (p.sender != null && host && p.bytes[0] == RoomCode.QUERY) {
            if (paused) return;
            byte[] response = lookup.answer(p.sender, p.bytes, invite);
            if (p.reply != null) {
                p.reply.accept(response);
            } else {
                routes.relay(p.relay, p.sender, response);
            }
            return;
        }
        if (invite == null) {
            if (p.sender != null && p.bytes[0] == RoomCode.ANSWER) {
                invite = lookup.resolve(localId, p.sender, p.bytes, accepts);
                prepareHello();
            }
            return;
        }
        if (p.bytes.length < 34) return;
        byte kind = p.bytes[0];
        if (kind == Wire.FRAME) {
            Peer peer = peers.get(ByteBuffer.wrap(p.bytes).getLong(1));
            if (peer == null || (p.sender != null && !Arrays.equals(peer.id, p.sender))) {
                return;
            }
            if (p.hairpin && !peer.candidates.contains(p.source)) return;
            byte[] plain = peer.channel.open(p.bytes);
            if (plain != null) {
                peer.receive(p, plain);
            }
            return;
        }
        if (host && kind == Wire.HELLO) {
            if (paused) return;
            Wire.Offer offer = Wire.read(invite, p.bytes, null, accepts);
            if (p.sender != null && !Arrays.equals(p.sender, offer.sender)) return;
            if (p.reply != null) p.reply.accept(EMPTY);
            for (Peer peer : peers.values()) {
                if (Arrays.equals(peer.id, offer.sender)) {
                    if (Arrays.equals(p.bytes, peer.request)) {
                        peer.welcome(p);
                    }
                    return;
                }
            }
            if (peers.size() >= MAX_PEERS) return;
            KeyPair key = Wire.ephemeral();
            Peer peer = new Peer(offer.sender, offer.addresses, key, offer.key, p.relay);
            peer.request = p.bytes;
            peer.answer = Wire.welcome(invite, identity, p.bytes, key);
            peers.put(peer.channel.tag, peer);
            peer.welcome(p);
        } else if (!host && peers.isEmpty() && kind == Wire.WELCOME) {
            if (p.sender != null && !Arrays.equals(p.sender, invite.host)) return;
            Wire.Offer offer = Wire.read(invite, p.bytes, hello, accepts);
            Peer peer = new Peer(invite.host, invite.addresses, guestKey, offer.key, p.relay);
            peer.observed = p.source;
            peers.put(peer.channel.tag, peer);
            if (signals != null) {
                signals.close();
            }
            routes.prefer(p.relay);
            // Older JDKs serialize reads and writes on SocketChannel stream adapters
            listener = new ServerSocket();
            listener.bind(LanGame.local(0), 1);
            listener.setSoTimeout(3);
            port = listener.getLocalPort();
            code = "";
            state = "READY";
        }
    }

    @Override
    public void close() {
        cancelled = true;
        // Polling takes at most 100 ms and avoids interrupting the shared ZIP channel on older Forge loaders
        finished.countDown();
    }

    public interface Monitor {
        Guest open(InetSocketAddress local);

        void log(String line);

        boolean detailed();
    }

    public interface Guest {
        // A null source means the direct route is unavailable
        void route(InetSocketAddress source);

        void close();
    }

    public static final class Visitor {
        public final long id; // Local connection ID. Guest-supplied names are untrusted
        public final int port;
        public final String name;
        public final InetSocketAddress direct;
        // Local payload rates in bytes per second and totals in bytes
        public final long upRate;
        public final long downRate;
        public final long uploaded;
        public final long downloaded;
        public final int latency; // Round-trip milliseconds, or -1 without a fresh echo

        public Visitor(long id, int port, String name, InetSocketAddress direct,
                       long upRate, long downRate, long uploaded, long downloaded, int latency) {
            this.id = id;
            this.port = port;
            this.name = name;
            this.direct = direct;
            this.upRate = upRate;
            this.downRate = downRate;
            this.uploaded = uploaded;
            this.downloaded = downloaded;
            this.latency = latency;
        }
    }

    private final class Peer {
        final byte[] id;
        final Wire.Channel channel;
        final RelayChoice choice = new RelayChoice(routes.regions());
        final Heartbeat udpPing = new Heartbeat();
        final long created = now();
        List<InetSocketAddress> candidates;
        List<InetSocketAddress> advertised = routes.candidates();
        int updatesLeft;
        long nextUpdate;
        InetSocketAddress probing;
        long lastSeen = created;
        long lastRelayPacket = created;
        long lastPing;
        long lastOpen;
        long lastSignal;
        long lastProbe;
        long lastStats;
        long udpSerial;
        volatile long directUntil;
        volatile int region;
        volatile boolean stopped;
        volatile InetSocketAddress path;
        InetSocketAddress observed;
        ReliableStream stream;
        TransferRates rates;
        Guest guest;
        InetSocketAddress reported;
        long connection;
        int bridgePort;
        int loggedRegion = Integer.MIN_VALUE;
        volatile String name;
        byte[] request;
        byte[] answer;

        Peer(byte[] id, List<InetSocketAddress> candidates, KeyPair key, byte[] other, int relay)
                throws GeneralSecurityException {
            this.id = id;
            this.candidates = candidates;
            this.region = relay;
            this.channel = new Wire.Channel(invite, host ? id : localId, key, other, host);
        }

        void welcome(Routes.Packet p) {
            if (p.source != null) {
                observed = p.source;
                routes.direct(p.source, answer);
            } else if (p.relay >= 0) {
                if (!routes.available(region)) {
                    region = p.relay;
                }
                routes.relay(p.relay, id, answer);
            } else {
                // Manual signaling lets both peers open their NAT mappings
                for (InetSocketAddress address : candidates) {
                    routes.direct(address, answer);
                }
            }
        }

        boolean direct(long time) {
            return !relayOnly && path != null && time < directUntil;
        }

        Visitor visitor(long time) {
            long up = stream.uploaded();
            long down = stream.downloaded();
            rates.update(time, up, down);
            InetSocketAddress current = direct(time) ? path : null;
            int latency = current != null ? udpPing.latency(time)
                    : routes.available(region) ? choice.latency(region, time) : -1;
            return new Visitor(connection, bridgePort, name, current, rates.up, rates.down, up, down, latency);
        }

        // Only a decrypted UDP PONG confirms a direct path to the guest
        void reportRoute(long time, boolean initial) {
            if (guest == null) return;
            InetSocketAddress current = direct(time) ? path : null;
            if (initial || !Objects.equals(reported, current)) {
                reported = current;
                guest.route(current);
            }
        }

        void tick(long time) {
            if (path != null && !direct(time)) {
                path = null;
                udpPing.reset();
            }
            reportRoute(time, false);
            if (stream != null && monitor != null) {
                int current = direct(time) ? -1 : region < 0 ? -2 : region;
                boolean stats = monitor.detailed() && (lastStats == 0 || time - lastStats >= 5000);
                if (loggedRegion != current || stats) {
                    String route = current == -1 ? "UDP" : current == -2 ? "pending" : "relay[" + current + "]";
                    log("bridge #" + bridgePort + " " + route + (stats ? stream.statistics() + routes.statistics(current) : ""));
                    loggedRegion = current;
                    if (stats) {
                        lastStats = time;
                    }
                }
            }
            if (pending != null && (lastOpen == 0 || time - lastOpen >= 500)) {
                lastOpen = time;
                send(OPEN, EMPTY);
            }
            if (lastPing != 0 && time - lastPing < (time - created < 3500 ? 300 : 1000)) {
                return;
            }
            lastPing = time;
            updateCandidates(time);
            if (direct(time)) {
                probing = path;
                routes.direct(path, seal(PING, udpPing.probe(++udpSerial, time)));
                return;
            }
            if (!relayOnly && stream == null && host && region < 0 && time - created < 12000) {
                for (InetSocketAddress a : candidates) {
                    routes.direct(a, answer);
                }
            }
            // Each path needs its own sequence so the shared replay window accepts a slower UDP probe
            if (!relayOnly && observed != null) {
                probe(observed, time);
            }
            if (!relayOnly && (time - created < 15000 || time - lastProbe > 10000)) {
                for (InetSocketAddress a : candidates) {
                    if (!a.equals(observed)) {
                        probe(a, time);
                    }
                }
                lastProbe = time;
            }
            if (lastSignal == 0 || time - lastSignal >= (time - created < 10000 ? 1000 : 3000)) {
                for (int i = 0; i < routes.regions(); i++) {
                    if (routes.available(i)) {
                        routes.send(i, id, seal(PING, choice.probe(i, time)));
                    }
                }
                lastSignal = time;
            } else {
                routes.relay(region, id, seal(PING, EMPTY));
            }
        }

        // A relay-only offer omits UDP candidates
        // Older peers ignore authenticated updates and stay on the relay
        private void updateCandidates(long time) {
            List<InetSocketAddress> current = routes.candidates();
            if (!advertised.equals(current)) {
                advertised = current;
                updatesLeft = current.isEmpty() ? 0 : 3;
                nextUpdate = 0;
            }
            if (relayOnly || updatesLeft == 0 || direct(time) || !routes.available(region) || time < nextUpdate) {
                return;
            }
            ByteBuffer data = ByteBuffer.allocate(38); // at most two IPv6 endpoints
            Invite.putAddresses(data, current);
            routes.relay(region, id, seal(CANDIDATES, Arrays.copyOf(data.array(), data.position())));
            updatesLeft--;
            nextUpdate = time + 1000;
        }

        private void probe(InetSocketAddress endpoint, long time) {
            byte[] echo = EMPTY;
            if (endpoint.getAddress() instanceof Inet4Address) {
                probing = endpoint;
                echo = udpPing.probe(Invite.RANDOM.nextLong() | 1L, time);
            }
            routes.direct(endpoint, seal(PING, echo));
        }

        void receive(Routes.Packet packet, byte[] plain) {
            lastSeen = now();
            if (packet.relay >= 0 && (!routes.available(region) || lastSeen - lastRelayPacket > 5000)) {
                region = packet.relay;
                if (!host) {
                    routes.prefer(region);
                }
            }
            if (packet.relay >= 0 && packet.relay == region) {
                lastRelayPacket = lastSeen;
            }
            switch (plain[0]) {
                case PING:
                    // Older peers send empty heartbeats instead of an eight-byte echo
                    byte[] echo = plain.length == 9 ? Arrays.copyOfRange(plain, 1, 9) : EMPTY;
                    if (packet.source != null) {
                        observed = packet.source;
                        routes.direct(packet.source, seal(PONG, echo));
                    } else {
                        routes.relay(packet.relay, id, seal(PONG, echo));
                    }
                    break;
                case PONG:
                    if (packet.source != null) {
                        boolean changed = !direct(lastSeen) || !packet.source.equals(path);
                        // A rewritten source must echo the challenge sent to this public candidate
                        if (packet.hairpin) {
                            if (!packet.source.equals(probing) || plain.length != 9
                                    || !udpPing.response(ByteBuffer.wrap(plain).getLong(1), lastSeen)) {
                                return;
                            }
                        } else if (!changed && plain.length == 9) {
                            udpPing.response(ByteBuffer.wrap(plain).getLong(1), lastSeen);
                        }
                        if (changed) {
                            if (!packet.hairpin) {
                                udpPing.reset();
                            }
                            choice.reset();
                        }
                        path = packet.source;
                        directUntil = lastSeen + DIRECT_TTL;
                        reportRoute(lastSeen, false);
                    } else if (packet.relay >= 0 && plain.length == 9) {
                        region = choice.response(region, packet.relay, ByteBuffer.wrap(plain).getLong(1), lastSeen);
                        if (!host) {
                            routes.prefer(region);
                        }
                    }
                    break;
                case CANDIDATES:
                    if (packet.relay >= 0 && plain.length > 1 && plain.length <= 39) {
                        candidates = Invite.addresses(ByteBuffer.wrap(plain, 1, plain.length - 1), accepts);
                        lastProbe = 0;
                    }
                    break;
                case OPEN:
                    if (host) {
                        if (stream == null) {
                            if (paused) {
                                stopped = true;
                                return;
                            }
                            try {
                                bridge(LanGame.connect(port));
                            } catch (IOException e) {
                                stopped = true;
                                return;
                            }
                        }
                        send(OPENED, EMPTY);
                    }
                    break;
                case OPENED:
                    if (!host && pending != null) {
                        try {
                            bridge(pending);
                            pending = null;
                            currentConnection = visitor(now());
                            state = "CONNECTED";
                        } catch (IOException e) {
                            stopped = true;
                        }
                    }
                    break;
                case DATA:
                    if (stream != null) {
                        stream.receive(Arrays.copyOfRange(plain, 1, plain.length));
                    }
                    break;
                case BYE:
                    stopped = true;
                    break;
                default:
                    break;
            }
        }

        void bridge(Socket tcp) throws IOException {
            try {
                stream = new ReliableStream(tcp, bytes -> send(DATA, bytes), () -> {
                    stopped = true;
                    if (guest != null) {
                        guest.close();
                    }
                }, host ? player -> name = player : null);
                bridgePort = tcp.getLocalPort();
                rates = new TransferRates(now());
                if (host) {
                    connection = CONNECTIONS.incrementAndGet();
                    if (monitor != null) {
                        guest = monitor.open((InetSocketAddress) tcp.getLocalSocketAddress());
                        reportRoute(now(), true);
                    }
                }
                stream.start();
            } catch (IOException e) {
                tcp.close();
                throw e;
            }
        }

        byte[] seal(byte type, byte[] data) {
            try {
                return channel.seal(type, data);
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }

        void send(byte type, byte[] data) {
            byte[] packet = seal(type, data);
            if (direct(now())) {
                routes.direct(path, packet);
            } else {
                routes.relay(region, id, packet);
            }
        }

        void close() {
            stopped = true;
            send(BYE, EMPTY);
            if (stream != null) {
                stream.close();
                log("bridge #" + bridgePort + " closed" +
                        (monitor != null && monitor.detailed() ? stream.statistics() : ""));
            }
        }
    }
}
