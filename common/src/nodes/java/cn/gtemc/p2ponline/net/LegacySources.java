package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LegacySources {
    private static final String HOST = "raw.githubusercontent.com";
    private static final Pattern PRODUCTION = Pattern.compile("(?ms)^pub mod prod\\s*\\{(.*?)^\\}[ \\t]*$");
    private static final Pattern CONSTANT = Pattern.compile(
            "(?m)^    pub const [A-Z][A-Z0-9_]*_RELAY_HOSTNAME: &str = \"([a-z0-9.-]+?)\\.?\";[ \\t]*$");

    private LegacySources() {
    }

    static NodeCatalog load(Path directory) {
        return LegacyCatalog.withUpdates(NodeCatalog.bundled(), read(directory, Source.STUN),
                read(directory, Source.MQTT), read(directory, Source.NOSTR), read(directory, Source.TRACKER));
    }

    private static String read(Path directory, Source source) {
        String text = NodeUpdates.read(directory, source.file, source.limit);
        return source.size(text) > 0 ? text : "";
    }

    static List<String> relays(Path directory) {
        Set<String> hosts = new LinkedHashSet<>(IrohRelay.DEFAULT_SERVERS);
        for (String host : cached(directory)) {
            if (hosts.size() == RelayCatalog.MAX_IROH) break;
            hosts.add(host);
        }
        hosts.add(RelayPiping.HOST);
        return Collections.unmodifiableList(new ArrayList<>(hosts));
    }

    // Only distinct public n0 production hosts may be added from a local snapshot
    private static Set<String> cached(Path directory) {
        Set<String> hosts = new LinkedHashSet<>();
        for (String host : NodeUpdates.read(directory, Source.IROH.file, 512).split("\\r?\\n")) {
            if (!RelayCatalog.validHost(host) || !hosts.add(host) || hosts.size() > RelayCatalog.MAX_IROH) {
                return Collections.emptySet();
            }
        }
        return hosts.size() < Source.IROH.minimum ? Collections.emptySet() : hosts;
    }

    static int refresh(Path directory) throws IOException {
        return refresh(directory, NodeUpdates::open, 15_000, Source.values());
    }

    // Only the caller writes completed downloads, so cancelled requests cannot replace a snapshot.
    static int refresh(Path directory, NodeUpdates.Connection connection, long timeoutMillis,
                       Source... sources) throws IOException {
        List<Callable<byte[]>> requests = new ArrayList<>();
        for (Source source : sources) {
            requests.add(() -> {
                byte[] bytes = NodeUpdates.download(new URL("https", HOST, source.path), source.limit, connection);
                if (source == Source.IROH) return parseRelays(directory, bytes);
                int next = source.size(NodeUpdates.decode(bytes));
                if (next == 0) {
                    throw new IOException("Invalid node list in " + source.file);
                }
                int previous = source.size(NodeUpdates.read(directory, source.file, source.limit));
                if (next * 2 < previous) {
                    throw new IOException("Unexpected shrinkage of " + source.file);
                }
                return bytes;
            });
        }
        ExecutorService pool = Executors.newFixedThreadPool(sources.length, task -> {
            Thread thread = new Thread(task, "P2P node list update");
            thread.setDaemon(true);
            return thread;
        });
        try {
            List<Future<byte[]>> results = pool.invokeAll(requests, timeoutMillis, TimeUnit.MILLISECONDS);
            int updated = 0;
            for (int i = 0; i < sources.length; i++) {
                NodeUpdates.checkInterrupted();
                try {
                    NodeUpdates.save(directory, sources[i].file, results.get(i).get());
                    updated++;
                } catch (ExecutionException | CancellationException | IOException | SecurityException e) {
                    System.err.println("Cannot update " + sources[i] + " (" + e + ")");
                }
            }
            NodeUpdates.checkInterrupted();
            return updated;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Node update interrupted");
        } finally {
            pool.shutdownNow();
        }
    }

    // Exclude staging, test code, tenant domains and comments
    private static byte[] parseRelays(Path directory, byte[] bytes) throws IOException {
        if (bytes.length > Source.IROH.limit) {
            throw new IOException("Oversized iroh directory");
        }
        String text = NodeUpdates.decode(bytes);
        Matcher modules = PRODUCTION.matcher(text);
        if (!modules.find()) {
            throw new IOException("Missing iroh production directory");
        }
        String production = modules.group(1);
        if (modules.find() || production.contains("/*")) {
            throw new IOException("Ambiguous iroh production directory");
        }
        Set<String> hosts = new LinkedHashSet<>();
        Matcher constants = CONSTANT.matcher(production);
        int listed = 0;
        int valid = 0;
        while (constants.find()) {
            listed++;
            String host = constants.group(1);
            if (!RelayCatalog.validHost(host)) continue;
            valid++;
            if (hosts.size() < RelayCatalog.MAX_IROH) {
                hosts.add(host);
            }
        }
        if (hosts.size() < Source.IROH.minimum || valid * 2 < listed || hosts.size() * 2 < cached(directory).size()) {
            throw new IOException("Incomplete iroh production directory");
        }
        return String.join("\n", hosts).getBytes(StandardCharsets.US_ASCII);
    }

    enum Source {
        STUN("/pradt2/always-online-stun/master/valid_hosts.txt", "stun.txt", 64 * 1024, 20),
        MQTT("/wiki/mqtt/mqtt.org/public_brokers.md", "mqtt.md", 256 * 1024, 2),
        NOSTR("/sesseor/nostr-relays-list/main/relays.txt", "nostr.txt", 256 * 1024, 50),
        TRACKER("/ngosang/trackerslist/master/trackers_all_ws.txt", "trackers.txt", 32 * 1024, 2),
        IROH("/n0-computer/iroh/main/iroh/src/defaults.rs", "iroh.txt", 64 * 1024, 2);

        final String path;
        final String file;
        final int limit;
        final int minimum;

        Source(String path, String file, int limit, int minimum) {
            this.path = path;
            this.file = file;
            this.limit = limit;
            this.minimum = minimum;
        }

        private static int brokers(String text) {
            int addresses = 0;
            int rows = 0;
            boolean needsPort = false;
            for (String raw : text.split("\\r\\n?|\\n")) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                rows++;
                if (line.startsWith("|")) {
                    line = line.substring(1).trim();
                }
                if (line.endsWith("|")) {
                    line = line.substring(0, line.length() - 1).trim();
                }
                int split = line.indexOf('|');
                if (split < 0) continue;
                String field = line.substring(0, split).trim();
                if (field.equalsIgnoreCase("_address_")) {
                    if (needsPort) return 0;
                    needsPort = true;
                    addresses++;
                } else if (field.equalsIgnoreCase("_port_")) {
                    if (!needsPort || line.substring(split + 1).trim().isEmpty()) return 0;
                    needsPort = false;
                }
            }
            // Allow for headings and prose around seven-line tables
            if (needsPort || addresses * 12 < rows) return 0;
            // The wiki also lists brokers that need credentials or use unsupported protocols
            Set<String> hosts = new HashSet<>();
            Set<String> secure = new HashSet<>();
            for (String url : BrokerListing.parse(text)) {
                String host = URI.create(url).getHost();
                hosts.add(host);
                if (url.startsWith("mqtts://") || url.startsWith("wss://")) {
                    secure.add(host);
                }
            }
            return hosts.size() * 3 >= addresses ? secure.size() : 0;
        }

        // Count distinct hosts usable by default, regardless of extra ports or paths
        int size(String text) {
            if (text.isEmpty()) return 0;
            int count = this == MQTT ? brokers(text) : lines(text);
            return count >= minimum ? count : 0;
        }

        private int lines(String text) {
            Set<String> hosts = new HashSet<>();
            int rows = 0;
            String[] lines = text.split("\\r\\n?|\\n", -1);
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) {
                    continue;
                }
                rows++;
                boolean supported;
                if (this == STUN) {
                    supported = NodeCatalog.validStun(line);
                    if (supported) {
                        hosts.add(line.substring(0, line.indexOf(':')).toLowerCase(Locale.ROOT));
                    }
                } else {
                    SignalEndpoint entry = SignalEndpoint.parse(this == NOSTR ? "nostr" : "webtorrent", line);
                    supported = entry != null;
                    if (supported && !entry.plaintext) {
                        hosts.add(entry.host);
                    }
                }
                if (!supported && i == lines.length - 1 && !completeAddress(line)) {
                    return 0;
                }
            }
            return hosts.size() * 3 >= rows * 2 ? hosts.size() : 0;
        }

        // An unsupported URL may end the file without a newline but never counts toward the minimum
        private boolean completeAddress(String line) {
            try {
                URI uri = URI.create(this == STUN ? "stun://" + line : line);
                return uri.getHost() != null && !uri.getRawAuthority().endsWith(":")
                        && (this != STUN || uri.getPort() > 0);
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }
    }
}
