package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

final class PeerJsSignal extends RtcSignal {
    private static final String LABEL = "p2ponline-v1";
    private static final Pattern GUEST = Pattern.compile(LABEL + "-guest-[0-9a-f]{32}");
    private final String room;
    private final String local;
    private volatile long heartbeat;

    PeerJsSignal(String topic, boolean host, BiConsumer<String, byte[]> receiver) throws IOException {
        super(topic, host, receiver);
        room = topic.replace('/', '-');
        // PeerServer routes offers to the room ID and stamps the guest ID on each offer
        local = host ? room : LABEL + "-guest-" + Signal.hex(Invite.random(16));
    }

    static void probe(String url, AddressPolicy addresses) throws IOException {
        // A temporary guest ID can receive OPEN without contacting a peer
        new PeerJsSignal(RoomSignals.topic(Invite.random(32)), false, (t, b) -> {
        }).start(url, addresses).close();
    }

    @Override
    String endpoint(String url) {
        return url + (url.contains("?") ? "&" : "?") + "key=peerjs&id=" + local + "&token=" + Signal.hex(Invite.random(16));
    }

    @Override
    protected void tick() throws IOException {
        long now = System.nanoTime();
        if (now - heartbeat >= TimeUnit.SECONDS.toNanos(5)) {
            write("{\"type\":\"HEARTBEAT\"}");
            heartbeat = now;
        }
    }

    @Override
    void transmit(String peer, String id, Map<String, Object> description) throws IOException {
        Map<String, Object> payload = Json.object("type", "data", "connectionId", "dc_" + id, "sdp", description);
        if (!host) {
            payload.put("label", LABEL);
            payload.put("reliable", true);
            payload.put("serialization", "raw");
        }
        write(Json.stringify(Json.object("type", host ? "ANSWER" : "OFFER", "dst", host ? peer : room,
                "payload", payload)));
    }

    @Override
    protected void message(String text) throws IOException {
        if (text.length() > 4096) return;
        Map<String, Object> message = Json.map(Json.parse(text));
        if (message == null) return;
        String type = Json.string(message.get("type"));
        if ("OPEN".equals(type)) {
            heartbeat = System.nanoTime();
            ready();
            return;
        }
        if ("ERROR".equals(type) || "ID-TAKEN".equals(type) || "INVALID-KEY".equals(type)) {
            throw new IOException("PeerServer rejected session");
        }
        if (!(host ? "OFFER" : "ANSWER").equals(type)) {
            return;
        }
        if (message.containsKey("dst") && !local.equals(message.get("dst"))) return;
        String src = Json.string(message.get("src"));
        if (src == null || (host ? !GUEST.matcher(src).matches() : !room.equals(src))) {
            return;
        }
        Map<String, Object> payload = Json.map(message.get("payload"));
        if (payload == null || !"data".equals(payload.get("type")) || host && !LABEL.equals(payload.get("label"))) {
            return;
        }
        String id = Json.string(payload.get("connectionId"));
        if (id != null && id.startsWith("dc_")) {
            receive(src, id.substring(3), payload.get("sdp"));
        }
    }
}
