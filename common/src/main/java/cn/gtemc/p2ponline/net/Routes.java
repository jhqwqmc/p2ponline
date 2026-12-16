package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.net.*;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import java.util.function.Predicate;

final class Routes implements AutoCloseable {
    static final int MTU = 1200;
    // UDP and relay workers feed the same queue on the room thread
    private final BlockingQueue<Packet> incoming;
    private final Network network;
    private final CountDownLatch shutdown = new CountDownLatch(1);
    private volatile AtomicReferenceArray<Relay> relays;
    private volatile boolean closed;
    private volatile boolean relayOnly;
    private List<Integer> order;
    private int piping = -1;
    private boolean listening;
    private volatile DatagramSocket udp;
    private volatile boolean hasPeers;
    private volatile int preferred = -1;
    private volatile boolean searching = true;
    private volatile long lastUnmatched;
    private volatile List<InetSocketAddress> candidates = new ArrayList<>();

    Routes(Network network) {
        this(network, new ArrayBlockingQueue<>(1024));
    }

    private Routes(Network network, BlockingQueue<Packet> incoming) {
        this.incoming = incoming;
        this.network = network;
        this.relays = new AtomicReferenceArray<>(network.count);
    }

    static List<Integer> relayOrder(List<String> hosts) {
        // Older peers need an original region among the first two iroh connections
        List<Integer> order = new ArrayList<>();
        int piping = hosts.indexOf(RelayPiping.HOST);
        int anchor = -1;
        for (int i = 0; i < hosts.size(); i++) {
            if (i != piping) {
                order.add(i);
            }
            if (anchor < 0 && IrohRelay.DEFAULT_SERVERS.contains(hosts.get(i))) {
                anchor = i;
            }
        }
        int position = order.indexOf(anchor);
        if (position > 1) {
            order.add(1, order.remove(position));
        }
        // Keep Piping at its measured rank when reordering iroh regions
        if (piping >= 0) {
            order.add(piping, piping);
        }
        return order;
    }

    static long relayDelay(int rank, int count, boolean piping) {
        return piping && rank > 0 && rank == count - 1 ? 4500L : rank * 450L;
    }

    static Thread worker(String name, Runnable run) {
        Thread thread = new Thread(run, "p2ponline-" + name);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    // Require one port-preserving STUN mapping
    // The room checks the other port against the authenticated candidate list
    static InetSocketAddress publicMapping(List<InetSocketAddress> local, int boundPort, int peerPort) {
        if (peerPort < 1024 || peerPort == boundPort) return null;
        InetSocketAddress mapped = null;
        for (InetSocketAddress address : local) {
            if (!(address.getAddress() instanceof Inet4Address)) continue;
            if (mapped != null || address.getPort() != boundPort || !Invite.usable(address.getAddress())) {
                return null;
            }
            mapped = new InetSocketAddress(address.getAddress(), peerPort);
        }
        return mapped;
    }

    Routes mailbox(KeyPair identity) {
        Routes result = new Routes(network, incoming);
        result.prefer(-1);
        result.startRelays(identity);
        return result;
    }

    private void startRelays(KeyPair identity) {
        listening = !searching;
        if (network.managed) {
            List<String> hosts = network.hosts();
            relays = new AtomicReferenceArray<>(hosts.size());
            piping = hosts.indexOf(RelayPiping.HOST);
            order = relayOrder(hosts);
        } else {
            order = new ArrayList<>();
            for (int i = 0; i < relays.length(); i++) {
                order.add(i);
            }
        }
        for (int index : order) {
            worker("relay-" + index, () -> maintain(index, identity));
        }
    }

    void start(KeyPair identity, boolean forceRelay) {
        relayOnly = forceRelay;
        startRelays(identity);
        if (!forceRelay) {
            startUdp(true);
        }
    }

    // The room thread keeps the socket idle to reuse its NAT mapping when direct traffic resumes
    void relayOnly(boolean value) {
        if (relayOnly == value) return;
        relayOnly = value;
        if (!value && !udpAvailable()) {
            startUdp(false);
        }
    }

    private void startUdp(boolean initial) {
        try {
            udp = new DatagramSocket(0);
            // A burst of 64 segments exceeds 64 KiB even before datagram headers
            try {
                if (udp.getReceiveBufferSize() < 256 * 1024) {
                    udp.setReceiveBufferSize(256 * 1024);
                }
            } catch (SocketException | SecurityException ignored) {
                // The default buffer still works
            }
            if (initial) {
                candidates = network.discover.apply(udp);
            }
            udp.setSoTimeout(1000);
            worker("udp", () -> {
                if (!initial && !relayOnly && !closed) {
                    candidates = network.discover.apply(udp);
                }
                readUdp();
            });
        } catch (SocketException unavailable) {
            if (udp != null) {
                udp.close();
            }
        }
    }

    private void maintain(int index, KeyPair identity) {
        int backoff = 5000;
        String key = network.managed ? RelayCatalog.key(network.hosts.get(index)) : null;
        try {
            if (shutdown.await(relayDelay(order.indexOf(index), order.size(), index == piping), TimeUnit.MILLISECONDS)) {
                return;
            }
            while (!closed) {
                if (!searching && redundant(index)) {
                    shutdown.await(3, TimeUnit.SECONDS);
                    continue;
                }
                long start = System.nanoTime();
                try (Relay relay = network.factory.connect(index, identity, (sender, bytes) -> {
                    if (!closed && sender.length == 32 && bytes.length > 0 && bytes.length <= MTU) {
                        incoming.offer(new Packet(index, sender, bytes, null));
                    }
                })) {
                    if (closed) return;
                    if (network.managed) {
                        NodeDirectory.measured(key, NodeDirectory.elapsed(start));
                    }
                    relays.set(index, relay);
                    backoff = 5000;
                    while (!closed && relay.isOpen()) {
                        if (!searching && redundant(index)) break;
                        shutdown.await(1, TimeUnit.SECONDS);
                    }
                } catch (IOException | RuntimeException ignored) {
                    if (network.managed && !closed) {
                        NodeDirectory.measured(key, -1);
                    }
                } finally {
                    relays.set(index, null);
                }
                shutdown.await(backoff, TimeUnit.MILLISECONDS);
                backoff = Math.min(60000, backoff * 2);
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
        }
    }

    List<InetSocketAddress> candidates() {
        return relayOnly ? Collections.emptyList() : candidates;
    }

    void prefer(int relay) {
        preferred = relay;
        searching = false;
    }

    void active(boolean active) {
        hasPeers = active;
    }

    boolean udpAvailable() {
        return udp != null && !udp.isClosed();
    }

    int count() {
        int n = 0;
        for (int i = 0; i < relays.length(); i++) {
            if (available(i)) {
                n++;
            }
        }
        return n;
    }

    int regions() {
        return relays.length();
    }

    String statistics(int index) {
        Relay relay = index < 0 ? null : relays.get(index);
        return relay == null ? "" : relay.statistics();
    }

    boolean available(int index) {
        Relay r = index < 0 ? null : relays.get(index);
        return r != null && r.isOpen();
    }

    // Break ties consistently when handshakes finish together
    private boolean redundant(int index) {
        int current = preferred;
        if (index == current) return false;
        // A UDP welcome can precede any shared relay, so keep looking for a fallback
        if (!listening && current < 0 && (relayOnly || lastUnmatched != 0
                && System.nanoTime() - lastUnmatched < TimeUnit.SECONDS.toNanos(5))) {
            return false;
        }
        // The host keeps a Piping inbox for guests without iroh and opens streams only on demand
        if (index == piping) {
            return !listening && (current < 0 || available(current));
        }
        // An early Piping match must leave both iroh regions available for probes
        int ahead = current != piping && available(current) ? 1 : 0;
        for (int i : order) {
            if (i == index) break;
            if (i != current && i != piping && available(i)) {
                ahead++;
            }
        }
        return ahead >= 2;
    }

    private void readUdp() {
        byte[] buf = new byte[MTU + 1];
        long refreshed = System.nanoTime();
        InetAddress localInterface = null;
        while (!closed) {
            try {
                // Refresh idle NAT bindings without taking the receiver away from an active game
                if (!relayOnly && !hasPeers && System.nanoTime() - refreshed > TimeUnit.SECONDS.toNanos(20)
                        && candidates.stream().anyMatch(a -> a.getAddress() instanceof Inet4Address)) {
                    List<InetSocketAddress> fresh = network.discover.apply(udp);
                    if (!fresh.isEmpty()) {
                        candidates = fresh;
                    }
                    localInterface = null;
                    refreshed = System.nanoTime();
                }
                DatagramPacket d = new DatagramPacket(buf, buf.length);
                udp.receive(d);
                if (relayOnly || d.getLength() == 0 || d.getLength() > MTU) {
                    continue;
                }
                InetSocketAddress source = (InetSocketAddress) d.getSocketAddress();
                boolean hairpin = !network.accepts.test(d.getAddress());
                if (hairpin) {
                    // NAT hairpinning can return a local interface address that must never be dialed
                    if (buf[0] != Wire.FRAME || d.getLength() < 34 || !hasPeers
                            || !(d.getAddress() instanceof Inet4Address) || !d.getAddress().isSiteLocalAddress()) {
                        continue;
                    }
                    if (!d.getAddress().equals(localInterface)) {
                        try {
                            if (NetworkInterface.getByInetAddress(d.getAddress()) == null) continue;
                        } catch (SecurityException unavailable) {
                            continue;
                        }
                        localInterface = d.getAddress();
                    }
                    source = publicMapping(candidates, udp.getLocalPort(), d.getPort());
                    if (source == null) continue;
                }
                incoming.offer(new Packet(-1, null, Arrays.copyOf(buf, d.getLength()), source, -1, hairpin));
            } catch (java.net.SocketTimeoutException idle) {
                // Recheck the binding on timeout
            } catch (IOException stopped) {
                if (udp.isClosed()) break;
            }
        }
    }

    void signal(int slot, byte[] from, byte[] bytes) {
        if (!closed) {
            incoming.offer(new Packet(-2, from, bytes, null, slot));
        }
    }

    Packet poll(long waitMillis) throws InterruptedException {
        return incoming.poll(Math.max(0, waitMillis), TimeUnit.MILLISECONDS);
    }

    void direct(InetSocketAddress destination, byte[] data) {
        if (relayOnly || destination == null || !udpAvailable() || closed) {
            return;
        }
        try {
            udp.send(new DatagramPacket(data, data.length, destination));
        } catch (IOException ignored) {
            // The session can fall back to WSS
        }
    }

    void relay(int index, byte[] destination, byte[] data) {
        if (closed) return;
        if (index < 0 && data.length > 0 && data[0] == Wire.FRAME) {
            lastUnmatched = System.nanoTime();
        }
        if (available(index) && deliver(index, destination, data)) return;
        // Only small signaling packets may fan out across regions
        for (int i = 0; i < relays.length(); i++) {
            if (available(i) && deliver(i, destination, data) && index >= 0) {
                break;
            }
        }
    }

    boolean send(int index, byte[] destination, byte[] data) {
        Relay r = relays.get(index);
        return r != null && r.canProbe(destination) && deliver(index, destination, data);
    }

    private boolean deliver(int index, byte[] destination, byte[] data) {
        Relay r = relays.get(index);
        if (r == null) return false;
        try {
            r.send(destination, data);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    @Override
    public void close() {
        closed = true;
        if (udp != null) {
            udp.close();
        }
        // Interrupting class loading can close the shared ZIP channel on older Forge loaders
        shutdown.countDown();
        for (int i = 0; i < relays.length(); i++) {
            Relay r = relays.getAndSet(i, null);
            if (r != null) {
                r.close();
            }
        }
    }

    static final class Packet {
        final int relay;
        final int signalSlot;
        final byte[] sender;
        final byte[] bytes;
        final InetSocketAddress source;
        final boolean hairpin;

        Packet(int relay, byte[] sender, byte[] bytes, InetSocketAddress source) {
            this(relay, sender, bytes, source, -1);
        }

        Packet(int relay, byte[] sender, byte[] bytes, InetSocketAddress source, int signalSlot) {
            this(relay, sender, bytes, source, signalSlot, false);
        }

        private Packet(int relay, byte[] sender, byte[] bytes, InetSocketAddress source, int signalSlot, boolean hairpin) {
            this.relay = relay;
            this.signalSlot = signalSlot;
            this.sender = sender;
            this.bytes = bytes;
            this.source = source;
            this.hairpin = hairpin;
        }
    }

    static final class Network {
        final Relay.Factory factory;
        final int count;
        final Function<DatagramSocket, List<InetSocketAddress>> discover;
        final Predicate<InetAddress> accepts;
        final boolean managed;
        private List<String> hosts;

        Network(Relay.Factory factory, int count, Function<DatagramSocket, List<InetSocketAddress>> discover,
                Predicate<InetAddress> accepts, boolean managed) {
            this.managed = managed;
            this.factory = managed ? (i, key, receive) -> RelayCatalog.connect(hosts.get(i), key, receive) : factory;
            this.count = count;
            this.discover = discover;
            this.accepts = accepts;
        }

        static Network production() {
            return new Network(null, 0, udp -> {
                List<InetSocketAddress> paths = new ArrayList<>();
                InetSocketAddress ipv6 = Invite.ipv6(udp.getLocalPort());
                if (ipv6 != null) {
                    paths.add(ipv6);
                }
                Stun.probe(udp).filter(a -> a.getPort() >= 1024 && Invite.usable(a.getAddress()))
                        .ifPresent(paths::add);
                return paths;
            }, Invite::usable, true);
        }

        // The mailbox and game workers share the same relay index mapping fixed by the room thread
        private List<String> hosts() {
            if (hosts == null) {
                hosts = new ArrayList<>(NodeDirectory.relayCandidates());
            }
            return hosts;
        }
    }
}
