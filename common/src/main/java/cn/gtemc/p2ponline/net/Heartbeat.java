package cn.gtemc.p2ponline.net;

import java.nio.ByteBuffer;

final class Heartbeat {
    private static final long EXPIRY = 6500;
    private long pending;
    private long sent;
    private long received;
    private int millis = -1;

    byte[] probe(long token, long now) {
        pending = token;
        sent = now;
        return ByteBuffer.allocate(Long.BYTES).putLong(token).array();
    }

    boolean response(long token, long now) {
        // A late echo belongs to an older probe and cannot be timed against sent
        if (token == 0 || pending != token) return false;
        pending = 0;
        long elapsed = now - sent;
        if (elapsed < 0 || elapsed > EXPIRY) return false;
        int sample = (int) Math.max(1, elapsed);
        millis = latency(now) < 0 ? sample : (millis + sample) / 2;
        received = now;
        return true;
    }

    int latency(long now) {
        return now - received > EXPIRY ? -1 : millis;
    }

    void reset() {
        pending = 0;
        millis = -1;
    }
}
