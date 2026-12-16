package cn.gtemc.p2ponline.net;

final class RelayChoice {
    // The local handshake only picks a starting region. Peer echoes measure the full route
    private final Heartbeat[] regions;
    private long serial;

    RelayChoice(int count) {
        regions = new Heartbeat[count];
        for (int i = 0; i < count; i++) {
            regions[i] = new Heartbeat();
        }
    }

    byte[] probe(int region, long now) {
        return regions[region].probe(++serial, now);
    }

    int response(int current, int region, long token, long now) {
        if (!regions[region].response(token, now)) return current;
        int previous = latency(current, now);
        if (previous < 0) return region;
        // Require a clear improvement so late replies cannot move traffic back to a slower region
        int threshold = Math.max(10, previous / 6);
        return latency(region, now) + threshold < previous ? region : current;
    }

    int latency(int region, long now) {
        return region < 0 ? -1 : regions[region].latency(now);
    }

    void reset() {
        for (Heartbeat region : regions) {
            region.reset();
        }
    }
}
