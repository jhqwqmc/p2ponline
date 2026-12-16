package cn.gtemc.p2ponline.net;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.zip.CRC32;

final class NodeTimings {
    static final int LIMIT = 8192;
    private static final long SUCCESS_TTL = TimeUnit.DAYS.toMillis(7);
    private static final long FAILURE_TTL = TimeUnit.MINUTES.toMillis(10);
    // PNT version, up to LIMIT records of SHA-256, timestamp and latency or -1, then CRC-32
    // Older readers skip the expired marker (0, -2)
    private static final long CHECKED = -2;
    private static final int FORMAT = 0x504E5401;
    private static final int WITH_COMPLETION = 0x504E5402;
    private static final int RECORD_BYTES = 32 + Long.BYTES * 2;
    private static final int FRAME_BYTES = Integer.BYTES * 2;
    // Only SHA-256 endpoint IDs survive latency expiry in the saved order
    private static final String ORDER_FILE = "node-order.txt";
    private final Map<ByteBuffer, Sample> samples = new LinkedHashMap<>();
    private final Set<ByteBuffer> checked = new LinkedHashSet<>();
    private final Map<ByteBuffer, Integer> order = new LinkedHashMap<>();
    private final Path directory;
    private final boolean pending;
    private final Clock clock;
    private volatile boolean writeFailed;
    // The v2 flags are covered by CRC and prevent directory updates from restarting completed scans
    private int completed;

    NodeTimings(Path directory) {
        this(directory, Clock.systemUTC());
    }

    NodeTimings(Path directory, Clock clock) {
        this(directory, clock, false);
    }

    NodeTimings(Path directory, Clock clock, boolean pending) {
        this.directory = directory;
        this.clock = clock;
        this.pending = pending;
        if (!pending) {
            loadOrder();
        }
        try {
            load();
        } catch (IOException | SecurityException unavailable) {
            // Measurements can still be ranked in memory
            samples.clear();
            checked.clear();
            completed = 0;
        }
    }

    static NodeTimings pending(Path directory) {
        return new NodeTimings(directory, Clock.systemUTC(), true);
    }

    private static int flag(NodeDirectory.Category kind) {
        switch (kind) {
            case SIGNAL:
                return 1;
            case STUN:
                return 2;
            case RELAY:
                return 4;
            default:
                throw new AssertionError(kind);
        }
    }

    private static ByteBuffer endpointId(String key) {
        if (key == null || key.length() > 1024) return null;
        try {
            URI uri = new URI(key);
            if (uri.getHost() == null || uri.getPort() < 1 || uri.getPort() > 65535
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                return null;
            }
            String scheme = uri.getScheme();
            if ("wss".equals(scheme) || "ws".equals(scheme) || "https".equals(scheme)
                    || "nostr+wss".equals(scheme) || "nostr+ws".equals(scheme)
                    || "webtorrent+wss".equals(scheme) || "peerjs+wss".equals(scheme)
                    || "ntfy+https".equals(scheme)) {
                if (!uri.getRawPath().startsWith("/")) return null;
            } else if (!("stun".equals(scheme) || "mqtts".equals(scheme) || "mqtt".equals(scheme)) || !uri.getRawPath().isEmpty()) {
                return null;
            }
            // Keep numeric hosts and WSS paths out of the file
            return ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (URISyntaxException invalid) {
            return null;
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static int checksum(byte[] bytes) {
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, bytes.length - Integer.BYTES);
        return (int) crc.getValue();
    }

    synchronized void measured(String key, long elapsedMillis) {
        ByteBuffer id = endpointId(key);
        if (id == null) return;
        long now = clock.millis();
        expire(now);
        put(id, new Sample(now, elapsedMillis < 0 ? -1 : elapsedMillis));
    }

    private void put(ByteBuffer id, Sample sample) {
        // Retries move a sample to the end of the measurement order
        checked.remove(id);
        samples.remove(id);
        if (samples.size() == LIMIT) {
            samples.remove(samples.keySet().iterator().next());
        }
        samples.put(id, sample);
        trimHistory();
    }

    private void trimHistory() {
        while (checked.size() + samples.size() > LIMIT) {
            checked.remove(checked.iterator().next());
        }
    }

    // A failure may expire before the first pass finishes
    // Keep its completion marker separate from routing data
    synchronized boolean attempted(String key) {
        ByteBuffer id = endpointId(key);
        return samples.containsKey(id) || checked.contains(id) || order.containsKey(id);
    }

    synchronized boolean completed(NodeDirectory.Category kind) {
        return (completed & flag(kind)) != 0;
    }

    synchronized void markCompleted(NodeDirectory.Category kind) {
        if (pending) throw new IllegalStateException();
        completed |= flag(kind);
    }

    synchronized void reset(NodeDirectory.Category kind, List<String> keys) {
        completed &= ~flag(kind);
        forget(keys);
    }

    // The background worker owns the pending file
    // Publish under the reader lock without replacing newer live or manual measurements
    synchronized void publishTo(NodeTimings live, List<String> keys) {
        if (!pending || live.pending) {
            throw new IllegalStateException();
        }
        long now = clock.millis();
        expire(now);
        synchronized (live) {
            live.expire(now);
            for (String key : keys) {
                ByteBuffer id = endpointId(key);
                Sample sample = samples.remove(id);
                if (checked.remove(id) && !live.samples.containsKey(id)) {
                    live.checked.add(id);
                }
                if (sample != null && !live.samples.containsKey(id)) {
                    live.put(id, sample);
                }
            }
            live.trimHistory();
        }
    }

    synchronized List<String> ranked(List<String> keys) {
        expire(clock.millis());
        if (samples.isEmpty() || keys.size() < 2) {
            return new ArrayList<>(keys);
        }
        List<String> successes = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        Map<String, Long> latency = new HashMap<>();
        for (String key : keys) {
            Sample sample = samples.get(endpointId(key));
            if (sample == null) {
                unknown.add(key);
            } else if (sample.elapsed < 0) {
                failures.add(key);
            } else {
                successes.add(key);
                latency.put(key, sample.elapsed);
            }
        }
        successes.sort(Comparator.comparingLong(latency::get));
        successes.addAll(unknown);
        successes.addAll(failures);
        return successes;
    }

    // A missing sample differs from a failed probe in every directory view
    synchronized Map<String, Long> snapshot(List<String> keys) {
        expire(clock.millis());
        Map<String, Long> result = new HashMap<>();
        for (String key : keys) {
            Sample sample = samples.get(endpointId(key));
            if (sample != null) {
                result.put(key, sample.elapsed < 0 ? -1L : Math.max(1, sample.elapsed));
            }
        }
        return result;
    }

    synchronized void forget(List<String> keys) {
        for (String key : keys) {
            ByteBuffer id = endpointId(key);
            samples.remove(id);
            checked.remove(id);
            order.remove(id);
        }
    }

    synchronized boolean hasLocal(List<String> keys) {
        expire(clock.millis());
        if (samples.isEmpty() && order.isEmpty()) return false;
        for (String key : keys) {
            ByteBuffer id = endpointId(key);
            Sample sample = samples.get(id);
            if (order.containsKey(id) || sample != null && sample.elapsed >= 0) {
                return true;
            }
        }
        return false;
    }

    synchronized boolean preferLocal(List<String> keys) {
        if (!hasLocal(keys)) return false;
        if (!order.isEmpty()) {
            Map<String, Integer> position = new HashMap<>();
            for (String key : keys) {
                Integer rank = order.get(endpointId(key));
                if (rank != null) {
                    position.put(key, rank);
                }
            }
            keys.sort(Comparator.comparingInt(key -> position.getOrDefault(key, Integer.MAX_VALUE)));
        }
        return true;
    }

    private void loadOrder() {
        String text = NodeUpdates.read(directory, ORDER_FILE, LIMIT * 44);
        if (text.isEmpty() || !text.endsWith("\n")) return;
        try {
            for (String line : text.split("\n")) {
                byte[] bytes = Base64.getUrlDecoder().decode(line);
                if (line.length() != 43 || bytes.length != 32) {
                    throw new IllegalArgumentException();
                }
                order.putIfAbsent(ByteBuffer.wrap(bytes), order.size());
            }
        } catch (IllegalArgumentException invalid) {
            order.clear();
        }
    }

    private void saveOrder() throws IOException {
        List<ByteBuffer> successes = new ArrayList<>();
        samples.forEach((id, sample) -> {
            if (sample.elapsed >= 0) {
                successes.add(id);
            }
        });
        successes.sort(Comparator.comparingLong(id -> samples.get(id).elapsed));
        Map<ByteBuffer, Integer> next = new LinkedHashMap<>();
        for (ByteBuffer id : successes) {
            next.put(id, next.size());
        }
        for (ByteBuffer id : order.keySet()) {
            if (next.size() == LIMIT) break;
            next.putIfAbsent(id, next.size());
        }
        order.clear();
        order.putAll(next);
        StringBuilder data = new StringBuilder(order.size() * 44);
        Base64.Encoder encode = Base64.getUrlEncoder().withoutPadding();
        for (ByteBuffer id : order.keySet()) {
            data.append(encode.encodeToString(id.array())).append('\n');
        }
        if (data.length() > 0 || Files.exists(directory.resolve(ORDER_FILE), LinkOption.NOFOLLOW_LINKS)) {
            NodeUpdates.save(directory, ORDER_FILE, data.toString().getBytes(StandardCharsets.US_ASCII));
        }
    }

    private void expire(long now) {
        samples.entrySet().removeIf(entry -> {
            Sample s = entry.getValue();
            if (s.time <= 0 || s.time > now) return true;
            if (now - s.time < (s.elapsed < 0 ? FAILURE_TTL : SUCCESS_TTL)) {
                return false;
            }
            checked.add(entry.getKey());
            return true;
        });
    }

    private String fileName() {
        return pending ? "node-pending.bin" : "node-timings.bin";
    }

    private void load() throws IOException {
        NodeUpdates.checkDirectory(directory);
        Path file = directory.resolve(fileName());
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return;
        long size = Files.size(file);
        if (size < FRAME_BYTES || size > FRAME_BYTES + Integer.BYTES + LIMIT * RECORD_BYTES) return;
        byte[] bytes = new byte[(int) size];
        try (DataInputStream in = new DataInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS))) {
            in.readFully(bytes);
            if (in.read() != -1) return;
        }
        ByteBuffer data = ByteBuffer.wrap(bytes);
        int format = data.getInt();
        if (data.getInt(bytes.length - Integer.BYTES) != checksum(bytes)) return;
        if (format == WITH_COMPLETION && !pending) {
            if ((size - FRAME_BYTES - Integer.BYTES) % RECORD_BYTES != 0) return;
            int flags = data.getInt();
            if ((flags & ~7) != 0) return;
            completed = flags;
        } else if (format != FORMAT || (size - FRAME_BYTES) % RECORD_BYTES != 0) {
            return;
        }
        while (data.remaining() >= RECORD_BYTES) {
            byte[] id = new byte[32];
            data.get(id);
            long time = data.getLong();
            long elapsed = data.getLong();
            if (elapsed >= -1) {
                samples.put(ByteBuffer.wrap(id), new Sample(time, elapsed));
            } else if (time == 0 && elapsed == CHECKED) {
                checked.add(ByteBuffer.wrap(id));
            }
        }
        expire(clock.millis());
    }

    boolean writeFailed() {
        return writeFailed;
    }

    // A manual save can resume automatic writes after a file becomes writable again
    synchronized boolean saveAutomatically() {
        if (writeFailed) return false;
        try {
            save();
            return true;
        } catch (IOException | SecurityException unavailable) {
            Logger.getLogger("p2ponline").log(Level.WARNING, "Could not save " + directory.resolve(fileName()), unavailable);
            return false;
        }
    }

    synchronized void save() throws IOException {
        try {
            writeSnapshot();
            writeFailed = false;
        } catch (IOException | SecurityException unavailable) {
            writeFailed = true;
            throw unavailable;
        }
    }

    private void writeSnapshot() throws IOException {
        expire(clock.millis());
        if (pending && samples.isEmpty() && checked.isEmpty()) {
            NodeUpdates.delete(directory, fileName());
            return;
        }

        int frame = completed == 0 ? FRAME_BYTES : FRAME_BYTES + Integer.BYTES;
        ByteBuffer data = ByteBuffer.allocate(frame + (samples.size() + checked.size()) * RECORD_BYTES);
        if (completed == 0) {
            data.putInt(FORMAT);
        } else {
            data.putInt(WITH_COMPLETION).putInt(completed);
        }
        checked.forEach(id -> data.put(id.duplicate()).putLong(0).putLong(CHECKED));
        samples.forEach((id, sample) -> data.put(id.duplicate()).putLong(sample.time).putLong(sample.elapsed));
        data.putInt(checksum(data.array()));
        NodeUpdates.save(directory, fileName(), data.array());
        if (!pending) {
            saveOrder();
        }
    }

    private static final class Sample {
        final long time;
        final long elapsed;

        Sample(long time, long elapsed) {
            this.time = time;
            this.elapsed = elapsed;
        }
    }
}
