package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

final class NtfySignal extends SignalSocket {
    private static final int BURST = 4;
    private static final Quota SHARED = new Quota();
    private final String topic;
    private final String channel;
    private final boolean host;
    private final BiConsumer<String, byte[]> receiver;
    private final URL endpoint;
    private final AddressPolicy addresses;
    private final Quota quota;
    private final ArrayBlockingQueue<byte[]> outgoing = new ArrayBlockingQueue<>(BURST);
    private final Thread publisher = new Thread(this::publishLoop, "p2ponline-ntfy-publisher");

    NtfySignal(String topic, boolean host, BiConsumer<String, byte[]> receiver, URL base,
               AddressPolicy addresses, Quota quota) throws IOException {
        if (!Signal.validTopic(topic)) throw new IOException("Invalid ntfy room");
        this.topic = topic;
        // ntfy allows a single path segment of at most 64 characters
        channel = topic.substring(topic.lastIndexOf('/') + 1);
        this.host = host;
        this.receiver = Objects.requireNonNull(receiver);
        this.quota = quota;
        this.addresses = addresses;
        endpoint = new URL(base, "/" + channel);
        publisher.setDaemon(true);
    }

    static Signal connect(String url, String topic, boolean host, BiConsumer<String, byte[]> receiver)
            throws IOException {
        if (!"https://ntfy.sh".equals(url)) {
            throw new IOException("Invalid ntfy endpoint");
        }
        return new NtfySignal(topic, host, receiver, new URL(url), PUBLIC, SHARED).subscribe("wss://ntfy.sh");
    }

    static void probe(String url) throws IOException {
        try (Signal signal = connect(url, RoomSignals.topic(Invite.random(32)), false, (t, b) -> {
        })) {
            // The open event confirms the subscription without publishing anything
            if (!signal.isOpen()) throw new IOException("ntfy subscription closed");
        }
    }

    private static long now() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    }

    Signal subscribe(String base) throws IOException {
        if (!quota.reserve(null, now())) throw new IOException("ntfy rate limited");
        String path = base + "/" + channel + "/ws";
        try {
            open(path, addresses);
            awaitReady();
            publisher.start();
            return this;
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    @Override
    protected void message(String text) throws IOException {
        Map<String, Object> event = Json.map(Json.parse(text));
        if (event == null || !channel.equals(event.get("topic"))) return;
        if ("open".equals(event.get("event"))) {
            ready();
            return;
        }
        if (!isOpen() || !"message".equals(event.get("event"))) return;
        String body = Json.string(event.get("message"));
        if (body == null || body.length() < 84 || body.length() > 472 || body.length() % 4 != 0) {
            return;
        }
        byte[] data;
        try {
            data = Base64.getDecoder().decode(body);
        } catch (IllegalArgumentException invalid) {
            return;
        }
        if (Signal.valid(data, !host)) {
            receiver.accept(topic, data);
        }
    }

    @Override
    public void send(String topic, byte[] data) throws IOException {
        enqueue(topic, null, data);
    }

    @Override
    public void reply(String topic, byte[] to, byte[] data) throws IOException {
        if (!host || to == null || to.length != 32) {
            throw new IOException("Invalid ntfy recipient");
        }
        enqueue(topic, to, data);
    }

    private void enqueue(String topic, byte[] to, byte[] data) throws IOException {
        if (!isOpen()) throw new IOException("ntfy closed");
        if (!this.topic.equals(topic) || !Signal.valid(data, host)) {
            throw new IOException("Invalid ntfy packet");
        }
        // Fresh reply nonces require throttling by guest and stage across reconnects
        String key = data[32] + Signal.hex(to == null ? Arrays.copyOf(data, 32) : to);
        if (quota.reserve(key, now())) {
            outgoing.offer(Base64.getEncoder().encode(data));
        }
    }

    private void publishLoop() {
        try {
            while (isOpen()) {
                // The WebSocket can disconnect while the queue is empty
                byte[] body = outgoing.poll(1, TimeUnit.SECONDS);
                if (body != null && isOpen()) {
                    post(body);
                }
            }
        } catch (InterruptedException stopped) {
            try {
                close();
            } finally {
                Thread.currentThread().interrupt();
            }
        } catch (IOException | RuntimeException failed) {
            close();
        }
    }

    private void post(byte[] body) throws IOException {
        addresses.checkHost(endpoint.getHost());
        HttpURLConnection http = (HttpURLConnection) endpoint.openConnection(Proxy.NO_PROXY);
        try {
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setConnectTimeout(5000);
            http.setReadTimeout(5000);
            http.setRequestMethod("POST");
            http.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            http.setRequestProperty("X-Cache", "no");
            http.setRequestProperty("X-Firebase", "no");
            http.setDoOutput(true);
            http.setFixedLengthStreamingMode(body.length);
            if (!isOpen() || quota.paused(now())) return;
            try (OutputStream output = http.getOutputStream()) {
                if (!isOpen()) return;
                output.write(body);
            }
            int status = http.getResponseCode();
            if (status == 429) {
                quota.pause(http.getHeaderFieldInt("Retry-After", 3600), now());
            }
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("ntfy HTTP status " + status);
            }
        } finally {
            http.disconnect();
        }
    }

    @Override
    public void close() {
        super.close();
        outgoing.clear();
        outgoing.offer(new byte[0]); // Wake the idle publisher while active HTTP requests use their own timeouts
    }

    // All rooms and probes share ntfy.sh's daily limit of 250 messages and burst limit of 60 requests
    // Drop redundant announcements to avoid delayed retries
    static final class Quota {
        private static final int DAILY_POSTS = 200;
        private static final int REFILL_MS = 5000;
        private static final int REPEAT_MS = 15000;
        private final ArrayDeque<Long> posts = new ArrayDeque<>();
        private final Map<String, Long> recent = new HashMap<>();
        private long scheduled = Long.MIN_VALUE;
        private long resumeAt = Long.MIN_VALUE;

        synchronized boolean reserve(String key, long now) {
            while (!posts.isEmpty() && now - posts.peek() >= TimeUnit.DAYS.toMillis(1)) {
                posts.remove();
            }
            if (now < resumeAt || posts.size() >= DAILY_POSTS || scheduled > now + (BURST - 1) * REFILL_MS) {
                return false;
            }
            if (key != null) {
                recent.values().removeIf(time -> now - time >= REPEAT_MS);
                if (recent.putIfAbsent(key, now) != null) return false;
                posts.add(now);
            }
            scheduled = Math.max(scheduled, now) + REFILL_MS;
            return true;
        }

        synchronized boolean paused(long now) {
            return now < resumeAt;
        }

        synchronized void pause(int seconds, long now) {
            resumeAt = Math.max(resumeAt, now + TimeUnit.SECONDS.toMillis(Math.max(60, seconds)));
        }
    }
}
