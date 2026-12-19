package cn.gtemc.p2ponline.net;

import cn.gtemc.p2ponline.net.NodeDirectory.Category;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

final class NodeSnapshot {
    static final String URL = "https://raw.githubusercontent.com/jhqwqmc/p2ponline/nodes/nodes.json";
    static final int LIMIT = 512 * 1024;
    static final String FILE = "nodes.bin";
    private static final String RESOURCE = "/p2ponline/nodes/nodes.json";
    final Set<String> stun = new LinkedHashSet<>();
    final Set<SignalEndpoint> signals = new LinkedHashSet<>();
    final Set<String> relays = new LinkedHashSet<>();
    final Map<Category, Set<String>> easyTier = new EnumMap<>(Category.class);

    NodeSnapshot() {
        for (Category kind : Category.values()) easyTier.put(kind, new LinkedHashSet<>());
    }

    static NodeSnapshot defaults() {
        NodeSnapshot result = new NodeSnapshot();
        NodeCatalog catalog = NodeCatalog.bundled();
        result.stun.addAll(catalog.stun);
        result.signals.addAll(catalog.signals);
        result.relays.addAll(IrohRelay.DEFAULT_SERVERS);
        result.relays.add(RelayPiping.HOST);
        for (Category kind : Category.values()) result.easyTier.get(kind).addAll(EasyTierDirectory.bundled(kind));
        return result;
    }

    private static class Bundled {
        static final NodeSnapshot INSTANCE = read();

        private static NodeSnapshot read() {
            try (InputStream input = NodeSnapshot.class.getResourceAsStream(RESOURCE)) {
                if (input != null) return parse(NodeUpdates.bounded(input, LIMIT));
            } catch (IOException invalid) {
                throw new IllegalStateException("Invalid bundled nodes.json", invalid);
            }
            return defaults();
        }
    }

    private static Map<String, Object> cache(Path directory) {
        try {
            byte[] bytes = NodeUpdates.readBytes(directory, FILE, LIMIT);
            try (InputStream input = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
                Map<String, Object> data = Json.map(Json.parse(NodeUpdates.decode(NodeUpdates.bounded(input, LIMIT))));
                if (data != null && Long.valueOf(1).equals(data.get("version"))) return data;
            }
        } catch (IOException | SecurityException ignored) {
        }
        return Json.object("version", 1);
    }

    private static void save(Path directory, Map<String, Object> data) throws IOException {
        if (data.size() == 1) {
            NodeUpdates.delete(directory, FILE);
            return;
        }
        byte[] bytes = Json.stringify(data).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > LIMIT) throw new IOException("Oversized node cache");
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
            gzip.write(bytes);
        }
        NodeUpdates.save(directory, FILE, compressed.toByteArray());
    }

    static synchronized void reset(Path directory, Category kind) throws IOException {
        Map<String, Object> data = cache(directory);
        data.remove(kind.name().toLowerCase(Locale.ROOT));
        if (kind == Category.SIGNAL) data.remove("plaintext");
        save(directory, data);
    }

    static synchronized void plaintext(Path directory, boolean allow) throws IOException {
        Map<String, Object> data = cache(directory);
        if (allow) data.put("plaintext", true);
        else data.remove("plaintext");
        save(directory, data);
    }

    static boolean plaintext(Path directory) {
        return Boolean.TRUE.equals(cache(directory).get("plaintext"));
    }

    static NodeSnapshot load(Path directory) {
        Map<String, Object> data = cache(directory);
        NodeSnapshot result = new NodeSnapshot();
        for (Category kind : Category.values()) {
            Map<String, Object> cached = Json.map(data.get(kind.name().toLowerCase(Locale.ROOT)));
            if (cached != null) {
                try {
                    result.readPage(kind, cached);
                    continue;
                } catch (IOException invalid) {
                    result.easyTier.get(kind).clear();
                }
            }
            NodeSnapshot base = Bundled.INSTANCE;
            if (kind == Category.STUN) result.stun.addAll(base.stun);
            if (kind == Category.SIGNAL) result.signals.addAll(base.signals);
            if (kind == Category.RELAY) result.relays.addAll(base.relays);
            result.easyTier.get(kind).addAll(base.easyTier.get(kind));
        }
        return result;
    }

    static byte[] download(NodeUpdates.Connection connection) throws IOException {
        FutureTask<byte[]> pending = new FutureTask<>(() -> NodeUpdates.download(new URL(URL), LIMIT, connection));
        Routes.worker("nodes-json", pending);
        try {
            return pending.get(15, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Node update interrupted");
        } catch (TimeoutException | ExecutionException failed) {
            throw new IOException("Cannot download nodes.json", failed);
        } finally {
            pending.cancel(true);
        }
    }

    static void refresh(Path directory, Category kind, NodeUpdates.Connection connection) throws IOException {
        NodeSnapshot snapshot = parse(download(connection));
        synchronized (NodeSnapshot.class) {
            Map<String, Object> data = cache(directory);
            data.put(kind.name().toLowerCase(Locale.ROOT), snapshot.page(kind));
            save(directory, data);
        }
    }

    static NodeSnapshot parse(byte[] bytes) throws IOException {
        if (bytes.length > LIMIT) throw new IOException("Oversized nodes.json");
        Map<String, Object> root = Json.map(Json.parse(NodeUpdates.decode(bytes)));
        if (root == null || !Long.valueOf(1).equals(root.get("version"))) throw new IOException("Invalid nodes.json");
        NodeSnapshot result = new NodeSnapshot();
        for (Category kind : Category.values()) {
            result.readPage(kind, Json.map(root.get(kind.name().toLowerCase(Locale.ROOT))));
        }
        return result;
    }

    private void readPage(Category kind, Map<String, Object> page) throws IOException {
        List<Object> nodes = page == null ? null : Json.list(page.get("nodes"));
        List<Object> shared = page == null ? null : Json.list(page.get("easytier"));
        if (nodes == null || nodes.isEmpty() || shared == null || shared.size() > 12) {
            throw new IOException("Invalid " + kind + " directory");
        }
        String prefix = kind == Category.STUN ? Stun.EASYTIER : "tcp://";
        for (Object item : shared) {
            String address = Json.string(item);
            if (address == null || !address.startsWith(prefix)
                    || !NodeCatalog.validHostPort(address.substring(prefix.length()))
                    || Integer.parseInt(address.substring(address.lastIndexOf(':') + 1)) < 1024
                    || kind == Category.RELAY && address.equals("tcp://" + EasyTierDirectory.DREAMLIFE)) {
                throw new IOException("Invalid EasyTier endpoint");
            }
            easyTier.get(kind).add(address);
        }
        Set<SignalEndpoint> endpoints = new LinkedHashSet<>();
        Set<String> addresses = new LinkedHashSet<>();
        for (Object item : nodes) {
            if (kind == Category.SIGNAL) {
                List<Object> row = Json.list(item);
                String type = row != null && row.size() == 2 ? Json.string(row.get(0)) : null;
                SignalEndpoint signal = type == null ? null : SignalEndpoint.parse(type, Json.string(row.get(1)));
                if (signal == null) throw new IOException("Invalid signal endpoint");
                endpoints.add(signal);
            } else {
                String address = Json.string(item);
                boolean valid = kind == Category.STUN ? address != null && NodeCatalog.validHostPort(address)
                        : RelayPiping.HOST.equals(address) || RelayCatalog.validHost(address);
                if (!valid) throw new IOException("Invalid " + kind + " endpoint");
                addresses.add(address);
            }
        }
        if (kind == Category.STUN) stun.addAll(addresses);
        if (kind == Category.SIGNAL) signals.addAll(endpoints);
        if (kind == Category.RELAY) relays.addAll(addresses);
    }

    private Map<String, Object> page(Category kind) {
        List<Object> nodes = new ArrayList<>();
        switch (kind) {
            case STUN: nodes.addAll(stun); break;
            case RELAY: nodes.addAll(relays); break;
            case SIGNAL:
                for (SignalEndpoint signal : signals) {
                    String type = signal.kind.name().toLowerCase(Locale.ROOT);
                    if (signal.kind == SignalEndpoint.Kind.MQTT) {
                        String scheme = signal.url.substring(0, signal.url.indexOf(':'));
                        type = scheme.startsWith("ws") ? "mqtt-" + scheme : scheme;
                    }
                    nodes.add(Arrays.asList(type, signal.url));
                }
                break;
        }
        return Json.object("nodes", nodes, "easytier", new ArrayList<>(easyTier.get(kind)));
    }

    byte[] encode() {
        Map<String, Object> root = Json.object("version", 1);
        for (Category kind : Category.values()) root.put(kind.name().toLowerCase(Locale.ROOT), page(kind));
        return (Json.stringify(root) + "\n").getBytes(StandardCharsets.UTF_8);
    }
}
