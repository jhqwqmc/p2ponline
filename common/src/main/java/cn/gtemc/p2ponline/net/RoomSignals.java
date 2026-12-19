package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;

final class RoomSignals implements AutoCloseable {
    private static final int MQTT = 0;
    private static final int MQTT_BACKUP = 1;
    private static final int NOSTR = 2;
    private static final int PEER = 3;
    private static final int TRACKER = 4;
    private static final int NTFY = 5;
    private static final int EASYTIER = 6;
    private static final int[] GUEST_DELAY_MS = {0, 600, 1200, 1800, 3000, 4400, 6500, 8500};
    private final AtomicReferenceArray<Signal> connections = new AtomicReferenceArray<>(EASYTIER);
    private final AtomicInteger pending = new AtomicInteger();
    private final CountDownLatch stopped = new CountDownLatch(1);
    private final String topic;
    private final byte[] local;
    private final boolean host;
    private final Receiver receiver;
    private volatile boolean closed;
    private long lastSend;

    RoomSignals(byte[] mailbox, byte[] local, boolean host, Receiver receiver) {
        this.topic = topic(mailbox);
        this.local = local;
        this.host = host;
        this.receiver = receiver;
    }

    static String topic(byte[] mailbox) {
        if (mailbox.length != 32) throw new IllegalArgumentException();
        return Signal.TOPIC_PREFIX + Signal.hex(mailbox);
    }

    static int group(SignalEndpoint endpoint) {
        switch (endpoint.kind) {
            case MQTT:
                return MQTT;
            case NOSTR:
                return NOSTR;
            case PEERJS:
                return PEER;
            case WEBTORRENT:
                return TRACKER;
            case NTFY:
                return NTFY;
            case EASYTIER:
                return EASYTIER;
            default:
                throw new AssertionError(endpoint.kind);
        }
    }

    static List<List<SignalEndpoint>> slots(List<SignalEndpoint> ranked, boolean allowPlaintext) {
        Map<Integer, List<SignalEndpoint>> groups = new LinkedHashMap<>();
        int sharedNode = EASYTIER;
        String firstBroker = null;
        for (SignalEndpoint node : ranked) {
            if (!node.plaintext || allowPlaintext) {
                int slot = node.kind == SignalEndpoint.Kind.EASYTIER ? sharedNode++ : group(node);
                if (slot == MQTT) {
                    if (firstBroker == null) firstBroker = node.host;
                    else if (!firstBroker.equals(node.host)) slot = MQTT_BACKUP;
                }
                groups.computeIfAbsent(slot, key -> new ArrayList<>()).add(node);
            }
        }
        return new ArrayList<>(groups.values());
    }

    static long delay(boolean host, int rank, int count) {
        if (rank == 0) return 0;
        int last = GUEST_DELAY_MS.length - 1;
        long initial = host ? rank * 350L : rank <= last ? GUEST_DELAY_MS[rank]
                : GUEST_DELAY_MS[last] + (rank - last) * 1500L;
        return Math.min(initial, 8000L * rank / (count - 1));
    }

    boolean firstAttemptsPending() {
        return pending.get() > 0;
    }

    Map<String, Long> start() {
        List<List<SignalEndpoint>> slots = slots(NodeDirectory.signalCandidates(), NodeDirectory.allowPlaintext());
        Map<String, Long> shared = new LinkedHashMap<>();
        int subscription = 0;
        for (int i = 0; i < slots.size(); i++) {
            List<SignalEndpoint> choices = slots.get(i);
            long delay = delay(host, i, slots.size());
            if (choices.get(0).kind == SignalEndpoint.Kind.EASYTIER) {
                shared.put(choices.get(0).url, delay);
            } else {
                int slot = subscription++;
                pending.incrementAndGet();
                Routes.worker("signal-" + slot, () -> maintain(slot, choices, delay));
            }
        }
        return shared;
    }

    private void maintain(int slot, List<SignalEndpoint> choices, long delay) {
        int attempt = 0;
        boolean firstPass = true;
        try {
            // A fast login can cancel slower fallbacks before they start
            if (stopped.await(delay, TimeUnit.MILLISECONDS)) {
                return;
            }
            while (!closed) {
                SignalEndpoint endpoint = choices.get(attempt % choices.size());
                if (endpoint.plaintext && !NodeDirectory.allowPlaintext()) {
                    choices.remove(endpoint);
                    if (choices.isEmpty()) return;
                    continue;
                }
                long start = System.nanoTime();
                try (Signal channel = endpoint.connect(topic, host, (name, bytes) -> receive(slot, name, bytes))) {
                    if (closed) return;
                    NodeDirectory.measured(endpoint.key, NodeDirectory.elapsed(start));
                    connections.set(slot, channel);
                    if (firstPass) {
                        firstPass = false;
                        pending.decrementAndGet();
                    }
                    while (!closed && channel.isOpen() && (!endpoint.plaintext || NodeDirectory.allowPlaintext())) {
                        if (stopped.await(500, TimeUnit.MILLISECONDS)) return;
                    }
                } catch (IOException | RuntimeException offline) {
                    if (closed || Thread.currentThread().isInterrupted()) return;
                    NodeDirectory.measured(endpoint.key, -1);
                } finally {
                    connections.set(slot, null);
                }
                attempt++;
                if (firstPass && attempt >= choices.size()) {
                    firstPass = false;
                    pending.decrementAndGet();
                }
                if (stopped.await(attempt % choices.size() == 0 ? 45000 : 800, TimeUnit.MILLISECONDS)) {
                    return;
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } finally {
            if (firstPass) pending.decrementAndGet();
        }
    }

    int count() {
        int result = 0;
        for (int i = 0; i < connections.length(); i++) {
            Signal current = connections.get(i);
            if (current != null && current.isOpen()) {
                result++;
            }
        }
        return result;
    }

    void receive(int slot, String channel, byte[] message) {
        if (closed || !topic.equals(channel) || !Signal.valid(message, !host)) {
            return;
        }
        byte[] from = Arrays.copyOf(message, 32);
        if (Arrays.equals(local, from)) return;
        receiver.accept(slot, from, Arrays.copyOfRange(message, 32, message.length));
    }

    private byte[] wrap(byte[] packet) {
        return ByteBuffer.allocate(32 + packet.length).put(local).put(packet).array();
    }

    void send(byte[] packet) {
        if (host || closed || packet.length < 29 || packet.length > 320 || count() == 0) {
            return;
        }
        if (packet[0] != RoomCode.QUERY && packet[0] != Wire.HELLO) return;
        long now = System.nanoTime();
        if (lastSend != 0 && now - lastSend < TimeUnit.SECONDS.toNanos(2)) return;
        lastSend = now;
        byte[] message = wrap(packet);
        for (int i = 0; i < connections.length(); i++) {
            Signal current = connections.get(i);
            if (current != null) {
                try {
                    current.send(topic, message);
                } catch (IOException failed) {
                    current.close();
                }
            }
        }
    }

    // A verified query gets one reply on the channel that delivered it
    void reply(int slot, byte[] to, byte[] packet) {
        if (!host || closed || slot < 0 || slot >= connections.length() || packet.length < 29
                || packet.length > 320 || packet[0] != RoomCode.ANSWER) {
            return;
        }
        Signal channel = connections.get(slot);
        if (channel != null) {
            try {
                channel.reply(topic, to, wrap(packet));
            } catch (IOException failed) {
                channel.close();
            }
        }
    }

    @Override
    public void close() {
        closed = true;
        // Interrupts can close the shared ZIP channel on older Forge loaders
        // The latch wakes idle workers without interrupting active handshakes
        stopped.countDown();
        boolean interrupted = Thread.interrupted();
        try {
            for (int i = 0; i < connections.length(); i++) {
                Signal signal = connections.getAndSet(i, null);
                if (signal != null) {
                    signal.close();
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    interface Receiver {
        void accept(int slot, byte[] from, byte[] message);
    }
}
