package cn.gtemc.p2ponline.net;

import cn.gtemc.p2ponline.config.ConfigFiles;
import com.github.jezza.TomlArray;
import com.github.jezza.TomlTable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

final class CustomNodes {
    private static final Logger LOGGER = Logger.getLogger("p2ponline");
    private static final String FILE = "custom.toml";
    private final Set<String> stun = new LinkedHashSet<>();
    private final Set<SignalEndpoint> signals = new LinkedHashSet<>();
    final Set<String> relays = new LinkedHashSet<>();
    final Set<String> easyTierRelays = new LinkedHashSet<>();
    final Set<String> easyTierSignals = new LinkedHashSet<>();
    final Set<String> easyTierStun = new LinkedHashSet<>();

    CustomNodes(Path directory) {
        createIfMissing(directory);
        TomlTable config;
        Path file = directory.resolve(FILE);
        try {
            NodeUpdates.checkDirectory(directory);
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return;
            config = ConfigFiles.read(file);
        } catch (IOException | RuntimeException e) {
            LOGGER.log(Level.WARNING, "Could not read " + file, e);
            return;
        }
        for (String key : Arrays.asList("stun", "signal", "relay")) {
            Object entries = config.get(key);
            if (!(entries instanceof TomlArray)) continue;
            for (Object entry : (TomlArray) entries) {
                if (entry instanceof String) add(key, ((String) entry).trim());
            }
        }
    }

    private void add(String key, String address) {
        String normalized = address.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("easytier+")) normalized = normalized.substring("easytier+".length());
        boolean udp = key.equals("stun");
        if (normalized.startsWith(udp ? "udp://" : "tcp://")) {
            Set<String> targets = udp ? easyTierStun : key.equals("relay") ? easyTierRelays : easyTierSignals;
            String hostPort = normalized.substring(6);
            if (targets.size() < RelayCatalog.MAX_EASYTIER && NodeCatalog.validHostPort(hostPort)) {
                targets.add(udp ? Stun.EASYTIER + hostPort : normalized);
            }
            return;
        }
        switch (key) {
            case "stun":
                NodeCatalog.addStun(stun, address.startsWith("stun://") ? address.substring(7) : address);
                break;
            case "relay":
                String host = address.toLowerCase(Locale.ROOT);
                if (relays.size() < RelayCatalog.MAX_IROH && IrohRelay.validHost(host)) {
                    relays.add(host);
                }
                break;
            case "signal":
                int scheme = address.indexOf("://");
                if (scheme < 1) return;
                String type = address.substring(0, scheme).toLowerCase(Locale.ROOT);
                int separator = type.indexOf('+');
                if (separator > 0) {
                    address = address.substring(separator + 1);
                    type = type.substring(0, separator);
                } else if (type.equals("ws") || type.equals("wss")) {
                    type = "mqtt-" + type;
                }
                SignalEndpoint endpoint = SignalEndpoint.parse(type, address);
                if (endpoint != null) signals.add(endpoint);
                break;
        }
    }

    private static void createIfMissing(Path directory) {
        Path file = directory.resolve(FILE);
        try {
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return;
            NodeUpdates.checkDirectory(directory);
            Files.createDirectories(directory);
            Files.write(file, Arrays.asList(
                    "stun = [",
                    "    # \"stun.example.org:3478\",",
                    "    # \"easytier+udp://easytier.example.org:11010\",",
                    "]",
                    "",
                    "signal = [",
                    "    # \"mqtts://mqtt.example.org:8883\",",
                    "    # \"nostr+wss://nostr.example.org\",",
                    "    # \"easytier+tcp://easytier.example.org:11010\",",
                    "]",
                    "",
                    "relay = [",
                    "    # \"relay.example.org\",",
                    "    # \"easytier+tcp://easytier.example.org:11010\",",
                    "]"
            ), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        } catch (FileAlreadyExistsException ignored) {
            // Another client created it first
        } catch (IOException | SecurityException e) {
            LOGGER.log(Level.WARNING, "Could not create " + file, e);
        }
    }

    NodeCatalog catalog() {
        return new NodeCatalog(stun, signals);
    }

    Set<String> easyTier(NodeDirectory.Category kind) {
        switch (kind) {
            case SIGNAL: return easyTierSignals;
            case STUN: return easyTierStun;
            case RELAY: return easyTierRelays;
            default: throw new AssertionError(kind);
        }
    }

    Collection<String> easyTier(NodeDirectory.Category kind, NodeSnapshot snapshot) {
        Set<String> configured = easyTier(kind);
        return snapshot == null || !configured.isEmpty() ? configured : snapshot.easyTier.get(kind);
    }

    NodeCatalog includeIn(NodeCatalog catalog) {
        return catalog.withAdditional(stun, signals);
    }
}
