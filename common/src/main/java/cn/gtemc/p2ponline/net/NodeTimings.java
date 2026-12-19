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
    private static final int LIVE_FORMAT = 0x504E5403;
    private static final int PENDING_FORMAT = 0x504E5003;
    private static final int ID_BYTES = 32;
    private static final int FRAME_BYTES = Integer.BYTES * 6;
    private final Map<ByteBuffer, Sample> samples = new LinkedHashMap<>();
    private final Set<ByteBuffer> checked = new LinkedHashSet<>();
    private Map<ByteBuffer, Integer> order = new LinkedHashMap<>();
    private final Path directory;
    private final boolean pending;
    private final Clock clock;
    private volatile boolean writeFailed;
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
        try {
            load();
        } catch (IOException | SecurityException unavailable) {
            // Measurements can still be ranked in memory
            samples.clear();
            checked.clear();
            order.clear();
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
            } else if (!("stun".equals(scheme) || "mqtts".equals(scheme) || "mqtt".equals(scheme)
                    || "easytier+tcp".equals(scheme) || "easytier+udp".equals(scheme)
                    || "easytier+rpc".equals(scheme)) || !uri.getRawPath().isEmpty()) {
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

    List<String> ranked(List<String> keys) {
        return ranked(keys, null);
    }

    List<String> ranked(List<String> keys, NodeTimings progress) {
        Map<String, Long> latency = progress == null ? new HashMap<>() : progress.snapshot(keys);
        latency.putAll(snapshot(keys));
        if (latency.isEmpty()) return new ArrayList<>(keys);
        List<String> result = new ArrayList<>(keys.size());
        List<String> unknown = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (String key : keys) {
            Long ms = latency.get(key);
            if (ms == null) unknown.add(key);
            else if (ms < 0) failed.add(key);
            else result.add(key);
        }
        result.sort(Comparator.comparingLong(latency::get));
        result.addAll(unknown);
        result.addAll(failed);
        return result;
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

    synchronized void restoreOrder(List<String> keys) {
        if (order.isEmpty() || keys.size() < 2) return;
        Map<String, Integer> position = new HashMap<>();
        for (String key : keys) {
            Integer rank = order.get(endpointId(key));
            if (rank != null) {
                position.put(key, rank);
            }
        }
        keys.sort(Comparator.comparingInt(key -> position.getOrDefault(key, Integer.MAX_VALUE)));
    }

    private Map<ByteBuffer, Integer> nextOrder() {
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
        return next;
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

    private static int size(int records, int expired, int ranks) {
        return FRAME_BYTES + records * (ID_BYTES + 2 * Long.BYTES) + (expired + ranks) * ID_BYTES;
    }

    private static ByteBuffer readId(ByteBuffer data) {
        byte[] id = new byte[ID_BYTES];
        data.get(id);
        return ByteBuffer.wrap(id);
    }

    private void load() throws IOException {
        NodeUpdates.checkDirectory(directory);
        Path file = directory.resolve(fileName());
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return;
        long length = Files.size(file);
        if (length < FRAME_BYTES || length > size(LIMIT, 0, pending ? 0 : LIMIT)) return;
        byte[] bytes = new byte[(int) length];
        try (DataInputStream in = new DataInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS))) {
            in.readFully(bytes);
            if (in.read() != -1) return;
        }
        ByteBuffer data = ByteBuffer.wrap(bytes);
        if (data.getInt() != (pending ? PENDING_FORMAT : LIVE_FORMAT)) return;
        if (data.getInt(bytes.length - Integer.BYTES) != checksum(bytes)) return;
        int flags = data.getInt();
        int records = data.getInt();
        int expired = data.getInt();
        int ranks = data.getInt();
        if (pending ? flags != 0 || ranks != 0 : (flags & ~7) != 0) return;
        if (records < 0 || records > LIMIT || expired < 0 || expired > LIMIT - records
                || ranks < 0 || ranks > LIMIT || length != size(records, expired, ranks)) return;
        for (int i = 0; i < records; i++) {
            ByteBuffer id = readId(data);
            long time = data.getLong();
            long elapsed = data.getLong();
            if (time <= 0 || elapsed < -1 || samples.containsKey(id)) {
                throw new IOException("Invalid node timing");
            }
            samples.put(id, new Sample(time, elapsed));
        }
        for (int i = 0; i < expired; i++) {
            ByteBuffer id = readId(data);
            if (samples.containsKey(id) || !checked.add(id)) throw new IOException("Duplicate node timing");
        }
        for (int i = 0; i < ranks; i++) {
            if (order.put(readId(data), i) != null) throw new IOException("Duplicate node rank");
        }
        completed = flags;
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

        Map<ByteBuffer, Integer> ranks = pending ? order : nextOrder();
        ByteBuffer data = ByteBuffer.allocate(size(samples.size(), checked.size(), ranks.size()));
        data.putInt(pending ? PENDING_FORMAT : LIVE_FORMAT).putInt(completed);
        data.putInt(samples.size()).putInt(checked.size()).putInt(ranks.size());
        samples.forEach((id, sample) -> data.put(id.array()).putLong(sample.time).putLong(sample.elapsed));
        checked.forEach(id -> data.put(id.array()));
        ranks.keySet().forEach(id -> data.put(id.array()));
        data.putInt(checksum(data.array()));
        NodeUpdates.save(directory, fileName(), data.array());
        order = ranks;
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
