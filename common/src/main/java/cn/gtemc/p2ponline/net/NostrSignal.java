package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;

final class NostrSignal extends SignalSocket {
    private static final long KIND = 20042;
    private static final long CLOCK_SKEW = 60;
    private static final long ACK_TIMEOUT = TimeUnit.SECONDS.toNanos(15);
    private final String subscription = Signal.hex(Invite.random(12));
    private final String topic;
    private final boolean host;
    private final List<List<String>> tags;
    private final BiConsumer<String, byte[]> receiver;
    private final NostrSchnorr signer;
    private final String publicKey;
    private final Map<String, Long> pending = new ConcurrentHashMap<>();
    // Signing runs on a separate thread to keep heartbeats and game traffic moving
    private final ThreadPoolExecutor publisher = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), task -> {
                Thread thread = new Thread(task, "p2ponline-nostr-signer");
                thread.setDaemon(true);
                return thread;
            });

    // Socket reader only
    private final Set<String> received = new LinkedHashSet<>();
    private long window = System.nanoTime();
    private int checks;

    private NostrSignal(String topic, boolean host, BiConsumer<String, byte[]> receiver) throws IOException {
        if (!Signal.validTopic(topic)) throw new IOException("Invalid room topic");
        this.topic = topic;
        this.host = host;
        this.tags = Collections.singletonList(Arrays.asList("t", topic));
        this.receiver = receiver;
        // Each NIP-01 subscription gets a temporary identity. Probes never sign events
        signer = receiver == null ? null : NostrSchnorr.generate();
        publicKey = signer == null ? null : Signal.hex(signer.publicKey());
    }

    static void probe(String url, AddressPolicy addresses) throws IOException {
        connect(url, RoomSignals.topic(Invite.random(32)), false, null, addresses).close();
    }

    static NostrSignal connect(String url, String topic, boolean host, BiConsumer<String, byte[]> receiver,
                               AddressPolicy addresses) throws IOException {
        NostrSignal client = new NostrSignal(topic, host, receiver);
        try {
            client.open(url, addresses);
            Map<String, Object> filter = Json.object("kinds", Collections.singletonList(KIND),
                    "#t", Collections.singletonList(topic), "since", now() - CLOCK_SKEW, "limit", 0);
            client.write(Json.stringify(Arrays.asList("REQ", client.subscription, filter)));
            client.awaitReady();
            return client;
        } catch (IOException | RuntimeException failure) {
            client.close();
            throw failure;
        }
    }

    private static long now() {
        return System.currentTimeMillis() / 1000;
    }

    private byte[] eventId(String key, long timestamp, String content) {
        String canonical = Json.stringify(Arrays.asList(0, key, timestamp, KIND, tags, content));
        return NostrSchnorr.sha256().digest(canonical.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void send(String topic, byte[] data) throws IOException {
        if (!isOpen() || signer == null) {
            throw new IOException("Nostr subscription closed");
        }
        if (!this.topic.equals(topic) || !Signal.valid(data, host)) {
            throw new IOException("Invalid Nostr room message");
        }
        String content = Invite.base64(data);
        try {
            publisher.execute(() -> publish(content));
        } catch (RejectedExecutionException busy) {
            throw new IOException("Nostr send queue unavailable", busy);
        }
    }

    private void publish(String content) {
        try {
            if (!isOpen()) return;
            if (pending.size() >= 32) {
                throw new IOException("Too many unacknowledged Nostr events");
            }
            long timestamp = now();
            byte[] digest = eventId(publicKey, timestamp, content);
            String id = Signal.hex(digest);
            String signature = Signal.hex(signer.sign(digest, Invite.random(32)));
            Map<String, Object> event = Json.object("id", id, "pubkey", publicKey, "created_at", timestamp,
                    "kind", KIND, "tags", tags, "content", content, "sig", signature);
            if (pending.putIfAbsent(id, System.nanoTime()) == null) {
                write(Json.stringify(Arrays.asList("EVENT", event)));
            }
        } catch (IOException | RuntimeException failed) {
            close();
        }
    }

    @Override
    protected void tick() throws IOException {
        long now = System.nanoTime();
        for (long sent : pending.values()) {
            if (now - sent >= ACK_TIMEOUT) {
                throw new IOException("Nostr acknowledgement timed out");
            }
        }
    }

    @Override
    protected void message(String text) throws IOException {
        if (text.length() > 4096) return;
        List<Object> frame;
        try {
            frame = Json.list(Json.parse(text));
        } catch (IOException malformed) {
            return;
        }
        if (frame == null || frame.size() < 2 || !(frame.get(1) instanceof String)) {
            return;
        }
        Object command = frame.get(0);
        if ("OK".equals(command)) {
            if (pending.remove(frame.get(1)) != null && (frame.size() < 4 || !Boolean.TRUE.equals(frame.get(2)))) {
                throw new IOException("Nostr event rejected");
            }
        } else if (subscription.equals(frame.get(1))) {
            if ("EOSE".equals(command) && frame.size() == 2) {
                ready();
            } else if ("CLOSED".equals(command)) {
                throw new IOException("Nostr subscription rejected");
            } else if ("EVENT".equals(command) && frame.size() == 3 && receiver != null && isOpen()) {
                receive(Json.map(frame.get(2)));
            }
        }
    }

    private void receive(Map<String, Object> event) {
        if (event == null || !Long.valueOf(KIND).equals(event.get("kind")) || !tags.equals(event.get("tags"))
                || !(event.get("created_at") instanceof Long)) {
            return;
        }
        long timestamp = (Long) event.get("created_at");
        long now = now();
        if (timestamp < now - CLOCK_SKEW || timestamp > now + CLOCK_SKEW) return;
        String id = Json.string(event.get("id"));
        String key = Json.string(event.get("pubkey"));
        String sig = Json.string(event.get("sig"));
        String content = Json.string(event.get("content"));
        if (id == null || id.length() != 64 || received.contains(id) || key == null || key.length() != 64
                || key.equals(publicKey) || sig == null || sig.length() != 128 || content == null) {
            return;
        }
        byte[] data;
        byte[] pubkey;
        byte[] signature;
        try {
            data = Invite.decode("", content);
            pubkey = Signal.unhex(key);
            signature = Signal.unhex(sig);
        } catch (IllegalArgumentException | IOException malformed) {
            return;
        }
        if (!Signal.valid(data, !host)) return;
        byte[] digest = eventId(key, timestamp, content);
        if (!Signal.hex(digest).equals(id)) return;
        // A relay can ignore subscription filters and flood the verifier
        long time = System.nanoTime();
        if (time - window >= TimeUnit.SECONDS.toNanos(1)) {
            checks = 0;
            window = time;
        }
        if (checks >= 32) return;
        checks++;
        if (!NostrSchnorr.verify(pubkey, digest, signature)) return;
        if (received.size() >= 128) {
            received.remove(received.iterator().next());
        }
        received.add(id);
        receiver.accept(topic, data);
    }

    @Override
    public void close() {
        super.close();
        publisher.getQueue().clear();
        publisher.shutdown();
    }
}
