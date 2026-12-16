package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

abstract class RtcSignal extends SignalSocket {
    // RFC 3264 sections 5 and 6 allow SDP without media streams. The session attribute carries
    // authenticated discovery while Room negotiates UDP or a relay without an RTC data channel
    private static final String ORIGIN = "v=0\r\no=- ";
    private static final String SESSION = " 0 IN IP4 0.0.0.0\r\ns=-\r\nt=0 0\r\na=p2ponline-v1:";
    private static final Pattern SDP = Pattern.compile(Pattern.quote(ORIGIN) + "[0-9]{1,19}"
            + Pattern.quote(SESSION) + "([A-Za-z0-9_-]{82,470})\r\n");
    private static final Pattern OFFER_ID = Pattern.compile("[0-9a-f]{20}");
    final boolean host;
    private final String topic;
    private final BiConsumer<String, byte[]> receiver;
    private final Map<String, Request> pending = new LinkedHashMap<>();
    private String query;
    private byte lastKind;
    private long lastOffer;

    RtcSignal(String topic, boolean host, BiConsumer<String, byte[]> receiver) throws IOException {
        if (!Signal.validTopic(topic)) throw new IOException("Invalid room topic");
        this.topic = topic;
        this.host = host;
        this.receiver = receiver;
    }

    final Signal start(String url, AddressPolicy addresses) throws IOException {
        if (url == null) throw new IOException("Missing signaling endpoint");
        try {
            open(endpoint(url), addresses);
            subscribe();
            awaitReady();
            return this;
        } catch (IOException | RuntimeException failed) {
            close();
            throw failed;
        }
    }

    String endpoint(String url) {
        return url;
    }

    void subscribe() throws IOException {
    }

    abstract void transmit(String peer, String id, Map<String, Object> description) throws IOException;

    private Map<String, Object> description(byte[] data) {
        String sdp = ORIGIN + (Invite.RANDOM.nextLong() & Long.MAX_VALUE) + SESSION + Invite.base64(data) + "\r\n";
        return Json.object("type", host ? "answer" : "offer", "sdp", sdp);
    }

    @Override
    public final void send(String topic, byte[] data) throws IOException {
        if (host) {
            reply(topic, null, data);
            return;
        }
        if (!isOpen() || !this.topic.equals(topic) || !Signal.valid(data, false)) {
            throw new IOException("Invalid room offer");
        }
        String id;
        synchronized (pending) {
            long now = System.nanoTime();
            if (lastKind == data[32] && now - lastOffer < retryNanos()) return;
            lastOffer = now;
            lastKind = data[32];
            id = Signal.hex(Invite.random(10));
            query = lastKind == RoomCode.QUERY ? id : null;
        }
        transmit(null, id, description(data));
    }

    long retryNanos() {
        return TimeUnit.SECONDS.toNanos(5);
    }

    @Override
    public final void reply(String topic, byte[] to, byte[] data) throws IOException {
        if (!isOpen() || !host || !this.topic.equals(topic) || !Signal.valid(data, true)
                || to != null && to.length != 32) {
            throw new IOException("Invalid room answer");
        }
        Request request;
        synchronized (pending) {
            // Concurrent guests require an explicitly addressed reply
            if (to == null && pending.size() != 1) return;
            request = pending.remove(to == null ? pending.keySet().iterator().next() : Invite.base64(to));
        }
        if (request != null && System.nanoTime() - request.received < TimeUnit.SECONDS.toNanos(30)) {
            transmit(request.peer, request.id, description(data));
        }
    }

    final void receive(String peer, String id, Object value) {
        if (!isOpen() || id == null || !OFFER_ID.matcher(id).matches()) {
            return;
        }
        Map<String, Object> description = Json.map(value);
        if (description == null || !(host ? "offer" : "answer").equals(description.get("type"))) {
            return;
        }
        String sdp = Json.string(description.get("sdp"));
        if (sdp == null) return;
        Matcher match = SDP.matcher(sdp);
        if (!match.matches()) return;
        byte[] data;
        try {
            data = Invite.decode("", match.group(1));
        } catch (IllegalArgumentException invalid) {
            return;
        }
        if (!Signal.valid(data, !host)) return;
        synchronized (pending) {
            if (!host) {
                if (!id.equals(query)) return;
                query = null;
            } else if (data[32] == RoomCode.QUERY) {
                // The room authenticates each query asynchronously before replying
                String guest = Invite.base64(Arrays.copyOf(data, 32));
                pending.put(guest, new Request(peer, id));
                if (pending.size() > 32) {
                    pending.remove(pending.keySet().iterator().next());
                }
            }
        }
        receiver.accept(topic, data);
    }

    private static final class Request {
        final String peer;
        final String id;
        final long received = System.nanoTime();

        Request(String peer, String id) {
            this.peer = peer;
            this.id = id;
        }
    }
}
