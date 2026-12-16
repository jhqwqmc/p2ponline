package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

final class WebTorrentSignal extends RtcSignal {
    private static final String PREFIX = "-PO0100-";
    private static final Pattern PEER = Pattern.compile(PREFIX + "[A-Za-z0-9_-]{12}");
    private final String peerId = PREFIX + Invite.base64(Invite.random(9));
    private final String hash;
    private volatile long interval = TimeUnit.SECONDS.toNanos(120);
    private volatile long announced;

    WebTorrentSignal(String topic, boolean host, BiConsumer<String, byte[]> receiver) throws IOException {
        super(topic, host, receiver);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(topic.getBytes(StandardCharsets.US_ASCII));
            // Trackers represent the 20 raw info_hash bytes as U+0000..U+00FF in JSON
            hash = new String(digest, 0, 20, StandardCharsets.ISO_8859_1);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IOException(impossible);
        }
    }

    static void probe(String url, AddressPolicy addresses) throws IOException {
        // Disconnect removes the temporary zero-offer announcement
        new WebTorrentSignal(RoomSignals.topic(Invite.random(32)), false, (t, b) -> {
        }).start(url, addresses).close();
    }

    private Map<String, Object> announce() {
        return Json.object("action", "announce", "info_hash", hash, "peer_id", peerId, "uploaded", 0,
                "downloaded", 0, "left", 1, "numwant", 0);
    }

    @Override
    void subscribe() throws IOException {
        Map<String, Object> request = announce();
        request.put("event", "started");
        write(Json.stringify(request));
        announced = System.nanoTime();
    }

    @Override
    long retryNanos() {
        return interval;
    }

    @Override
    protected void tick() throws IOException {
        // Guests announce with offers while hosts renew even when idle
        if (host && System.nanoTime() - announced >= interval) {
            write(Json.stringify(announce()));
            announced = System.nanoTime();
        }
    }

    @Override
    void transmit(String peer, String id, Map<String, Object> description) throws IOException {
        Map<String, Object> request = announce();
        if (host) {
            request.put("to_peer_id", peer);
            request.put("offer_id", id);
            request.put("answer", description);
        } else {
            request.put("numwant", 1);
            request.put("offers", Collections.singletonList(Json.object("offer_id", id, "offer", description)));
        }
        write(Json.stringify(request));
    }

    @Override
    protected void message(String text) throws IOException {
        if (text.length() > 4096) return;
        Map<String, Object> message = Json.map(Json.parse(text));
        if (message == null || message.containsKey("info_hash") && !hash.equals(message.get("info_hash"))) {
            return;
        }
        if (message.containsKey("failure reason")) {
            throw new IOException("Tracker rejected announce");
        }
        if (!"announce".equals(message.get("action")) || !hash.equals(message.get("info_hash"))) {
            return;
        }
        if (!message.containsKey("offer") && !message.containsKey("answer")) {
            Object seconds = message.get("interval");
            if (seconds instanceof Number && ((Number) seconds).longValue() > 0) {
                interval = TimeUnit.SECONDS.toNanos(Math.max(30, ((Number) seconds).longValue()));
            } else if (!(message.get("complete") instanceof Number)) {
                return;
            }
            ready();
            return;
        }
        if (message.containsKey("to_peer_id") && !peerId.equals(message.get("to_peer_id"))) return;
        String peer = Json.string(message.get("peer_id"));
        if (peer == null || peerId.equals(peer) || !PEER.matcher(peer).matches()) {
            return;
        }
        receive(peer, Json.string(message.get("offer_id")), message.get(host ? "offer" : "answer"));
    }
}
