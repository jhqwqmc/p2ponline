package cn.gtemc.p2ponline.net;

import java.util.ArrayDeque;

final class TransferRates {
    private static final long WINDOW = 1000;
    // Only the room thread samples the last second of game traffic
    private final ArrayDeque<Sample> recent = new ArrayDeque<>();
    long up;
    long down;
    private Sample baseline;

    TransferRates(long now) {
        baseline = new Sample(now, 0, 0);
    }

    void update(long now, long uploaded, long downloaded) {
        while (!recent.isEmpty() && now - recent.peekFirst().time >= WINDOW) {
            baseline = recent.removeFirst();
        }
        // Include the quiet part of the first second to avoid a spike from a single login packet
        long elapsed = Math.max(WINDOW, now - baseline.time);
        up = Math.round((uploaded - baseline.uploaded) * 1000.0 / elapsed);
        down = Math.round((downloaded - baseline.downloaded) * 1000.0 / elapsed);
        recent.addLast(new Sample(now, uploaded, downloaded));
    }

    private static final class Sample {
        final long time;
        final long uploaded;
        final long downloaded;

        Sample(long time, long uploaded, long downloaded) {
            this.time = time;
            this.uploaded = uploaded;
            this.downloaded = downloaded;
        }
    }
}
