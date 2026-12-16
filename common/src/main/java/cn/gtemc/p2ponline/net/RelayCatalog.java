package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class RelayCatalog {
    static final int MAX_IROH = 8;
    static final String FILE = "iroh.txt";
    private static final int MIN_IROH = 2;
    private static final String SOURCE = "https://raw.githubusercontent.com/n0-computer/iroh/main/iroh/src/defaults.rs";
    private static final int MAX_SOURCE = 64 * 1024;
    private static final Pattern PRODUCTION = Pattern.compile("(?ms)^pub mod prod\\s*\\{(.*?)^\\}[ \\t]*$");
    private static final Pattern CONSTANT = Pattern.compile(
            "(?m)^    pub const [A-Z][A-Z0-9_]*_RELAY_HOSTNAME: &str = \"([a-z0-9.-]+?)\\.?\";[ \\t]*$");
    private static final Pattern REGION = Pattern.compile("[a-z]{2,8}[0-9]{1,2}-[1-9][0-9]{0,2}\\.relay\\.n0\\.iroh\\.link");

    private RelayCatalog() {
    }

    static List<String> load(Path directory) {
        if (IrohRelay.SERVERS != IrohRelay.DEFAULT_SERVERS) return IrohRelay.SERVERS;
        Set<String> hosts = new LinkedHashSet<>(IrohRelay.DEFAULT_SERVERS);
        for (String host : cached(directory)) {
            if (hosts.size() == MAX_IROH) break;
            hosts.add(host);
        }
        hosts.add(RelayPiping.HOST);
        return Collections.unmodifiableList(new ArrayList<>(hosts));
    }

    // Only distinct public n0 production hosts may be added from a local snapshot
    private static Set<String> cached(Path directory) {
        Set<String> hosts = new LinkedHashSet<>();
        for (String host : NodeUpdates.read(directory, FILE, 512).split("\\r?\\n")) {
            if (!REGION.matcher(host).matches() || !hosts.add(host) || hosts.size() > MAX_IROH) {
                return Collections.emptySet();
            }
        }
        return hosts.size() < MIN_IROH ? Collections.emptySet() : hosts;
    }

    static List<String> refresh(Path directory) throws IOException {
        FutureTask<byte[]> fetch = new FutureTask<>(() -> NodeUpdates.download(new URL(SOURCE), MAX_SOURCE));
        Routes.worker("iroh-directory", fetch);
        try {
            return update(directory, fetch.get(15, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted updating relays", interrupted);
        } catch (TimeoutException | ExecutionException failure) {
            throw new IOException("Cannot download the iroh relay directory", failure);
        } finally {
            fetch.cancel(true);
        }
    }

    // Exclude staging, test code, tenant domains and comments
    static List<String> update(Path directory, byte[] bytes) throws IOException {
        if (bytes.length > MAX_SOURCE) {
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
            if (!REGION.matcher(host).matches()) continue;
            valid++;
            if (hosts.size() < MAX_IROH) {
                hosts.add(host);
            }
        }
        if (hosts.size() < MIN_IROH || valid * 2 < listed || hosts.size() * 2 < cached(directory).size()) {
            throw new IOException("Incomplete iroh production directory");
        }
        NodeUpdates.save(directory, FILE, String.join("\n", hosts).getBytes(StandardCharsets.US_ASCII));
        return load(directory);
    }

    static String protocol(String host) {
        return RelayPiping.HOST.equals(host) ? "Piping" : "iroh";
    }

    static String key(String host) {
        return RelayPiping.HOST.equals(host) ? "https://" + host + ":443/" : "wss://" + host + ":443/relay";
    }

    static boolean probe(String host) throws IOException {
        if (RelayPiping.HOST.equals(host)) return RelayPiping.probe();
        try (Relay client = IrohRelay.connect(host, IrohRelay.identity(), (from, data) -> {
        })) {
            return client.isOpen();
        }
    }

    static Relay connect(String host, KeyPair identity, BiConsumer<byte[], byte[]> receive) throws IOException {
        return RelayPiping.HOST.equals(host)
                ? RelayPiping.connect(identity, receive)
                : IrohRelay.connect(host, identity, receive);
    }
}
