package cn.gtemc.p2ponline.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

final class NodeUpdates {
    static final String PLAIN_FILE = "allow-plaintext.txt";
    private static final String HOST = "raw.githubusercontent.com";
    private static final Pattern INVALID_TEXT = Pattern.compile(
            "[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f\\x7f-\\x9f\\ufffd]"
                    + "|(?i)<!doctype\\b|</?(?:html|head|body|title|script|pre|iframe|div|table)\\b");

    private NodeUpdates() {
    }

    // Startup uses local snapshots. A refresh replaces each source only after validation
    static NodeCatalog load(Path directory) {
        return NodeCatalog.bundled().withUpdates(read(directory, Source.STUN), read(directory, Source.MQTT),
                read(directory, Source.NOSTR), read(directory, Source.TRACKER));
    }

    private static String read(Path directory, Source source) {
        String text = read(directory, source.file, source.limit);
        return source.size(text) > 0 ? text : "";
    }

    static String decode(byte[] bytes) throws IOException {
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        if (INVALID_TEXT.matcher(text).find()) {
            throw new IOException("Invalid directory text");
        }
        return text.startsWith("\ufeff") ? text.substring(1) : text;
    }

    static String read(Path directory, String name, int limit) {
        Path file = directory.resolve(name);
        try {
            checkDirectory(directory);
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                    || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                return "";
            }
            try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                return decode(bounded(input, limit));
            }
        } catch (IOException | SecurityException ignored) {
            return "";
        }
    }

    private static HttpURLConnection open(URL url) throws IOException {
        if (!"https".equals(url.getProtocol())) {
            throw new IOException("Expected an HTTPS directory");
        }
        for (InetAddress ip : InetAddress.getAllByName(url.getHost())) {
            if (!Invite.usable(ip)) {
                throw new IOException("Non-public directory address");
            }
        }
        return (HttpURLConnection) url.openConnection();
    }

    static boolean refresh(Path directory, NodeDirectory.Category category) throws IOException {
        return refresh(directory, category, NodeUpdates::open, 15_000);
    }

    static boolean refresh(Path directory, NodeDirectory.Category category, Connection connection,
                           long timeoutMillis) throws IOException {
        switch (category) {
            case STUN:
                return refreshSources(directory, connection, timeoutMillis, Source.STUN);
            case SIGNAL:
                return refreshSources(directory, connection, timeoutMillis, Source.MQTT, Source.NOSTR, Source.TRACKER);
            default:
                throw new IllegalArgumentException("Relay sources are managed by RelayCatalog");
        }
    }

    // The deadline includes DNS, TLS and slow responses
    // Only the caller writes completed downloads
    static boolean refreshSources(Path directory, Connection connection, long timeoutMillis,
                                  Source... sources) throws IOException {
        List<Callable<byte[]>> requests = new ArrayList<>();
        for (Source source : sources) {
            requests.add(() -> {
                byte[] bytes = download(new URL("https", HOST, source.path), source.limit, connection);
                int next = source.size(decode(bytes));
                if (next == 0) {
                    throw new IOException("Invalid node list in " + source.file);
                }
                int previous = source.size(read(directory, source.file, source.limit));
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
            IOException failure = new IOException("No node lists could be updated");
            int updated = 0;
            for (int i = 0; i < sources.length; i++) {
                checkInterrupted();
                try {
                    save(directory, sources[i].file, results.get(i).get());
                    updated++;
                } catch (ExecutionException | CancellationException | IOException | SecurityException e) {
                    failure.addSuppressed(e);
                }
            }
            checkInterrupted();
            if (updated == 0) throw failure;
            return updated == sources.length;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Node update interrupted");
        } finally {
            pool.shutdownNow();
        }
    }

    static byte[] download(URL url, int limit) throws IOException {
        return download(url, limit, NodeUpdates::open);
    }

    private static byte[] download(URL url, int limit, Connection connection) throws IOException {
        HttpURLConnection http = connection.open(url);
        try {
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setConnectTimeout(5_000);
            http.setReadTimeout(8_000);
            http.setRequestProperty("Accept-Encoding", "identity");
            int status = http.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("Node list HTTP status " + status);
            }
            String type = http.getContentType();
            if (type != null && type.toLowerCase(Locale.ROOT).contains("html")) {
                throw new IOException("Expected a text directory");
            }
            long length = http.getContentLengthLong();
            if (length > limit) throw new IOException("Node list too large");
            try (InputStream input = http.getInputStream()) {
                byte[] bytes = bounded(input, limit);
                if (length >= 0 && length != bytes.length) {
                    throw new IOException("Incomplete node list");
                }
                return bytes;
            }
        } finally {
            http.disconnect();
        }
    }

    private static byte[] bounded(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int n;
        while ((n = input.read(buffer, 0, Math.min(buffer.length, limit + 1 - output.size()))) >= 0) {
            checkInterrupted();
            if (output.size() + n > limit) {
                throw new IOException("Node list too large");
            }
            output.write(buffer, 0, n);
        }
        return output.toByteArray();
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Node update interrupted");
        }
    }

    static void checkDirectory(Path directory) throws IOException {
        for (Path p = directory; p != null; p = p.getParent()) {
            if (Files.isSymbolicLink(p)) {
                throw new IOException("Linked node directory");
            }
        }
    }

    private static void checkFile(Path file) throws IOException {
        if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Invalid node file " + file.getFileName());
        }
    }

    static void reset(Path directory, NodeDirectory.Category kind) throws IOException {
        String[] files;
        switch (kind) {
            case SIGNAL:
                files = new String[]{Source.MQTT.file, Source.NOSTR.file, Source.TRACKER.file, PLAIN_FILE};
                break;
            case STUN:
                files = new String[]{Source.STUN.file};
                break;
            case RELAY:
                files = new String[]{RelayCatalog.FILE};
                break;
            default:
                throw new AssertionError(kind);
        }
        delete(directory, files);
    }

    static void delete(Path directory, String... files) throws IOException {
        checkDirectory(directory);
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) return;
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Invalid cache directory");
        }
        // Check the entire list before removing any files
        for (String file : files) {
            checkFile(directory.resolve(file));
        }
        for (String file : files) {
            Files.deleteIfExists(directory.resolve(file));
        }
    }

    static void save(Path directory, String file, byte[] bytes) throws IOException {
        checkInterrupted();
        checkDirectory(directory);
        Files.createDirectories(directory);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Invalid cache directory");
        }
        Path target = directory.resolve(file);
        checkFile(target);
        Path temporary = Files.createTempFile(directory, file, ".tmp");
        try {
            Files.write(temporary, bytes, StandardOpenOption.WRITE, StandardOpenOption.SYNC, LinkOption.NOFOLLOW_LINKS);
            checkInterrupted();
            Files.move(temporary, target,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    enum Source {
        STUN("/pradt2/always-online-stun/master/valid_hosts.txt", "stun.txt", 64 * 1024, 20),
        MQTT("/wiki/mqtt/mqtt.org/public_brokers.md", "mqtt.md", 256 * 1024, 2),
        NOSTR("/sesseor/nostr-relays-list/main/relays.txt", "nostr.txt", 256 * 1024, 50),
        TRACKER("/ngosang/trackerslist/master/trackers_all_ws.txt", "trackers.txt", 32 * 1024, 2);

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

    interface Connection {
        HttpURLConnection open(URL url) throws IOException;
    }
}
