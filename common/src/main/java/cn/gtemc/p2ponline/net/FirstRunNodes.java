package cn.gtemc.p2ponline.net;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class FirstRunNodes {
    private static final String RESOURCE = "/p2ponline/nodes/first-run.tsv";
    static final FirstRunNodes BUNDLED = load();

    // Bundled rankings never count as local measurements
    private final Map<String, Integer> positions = new LinkedHashMap<>();
    private final List<SignalEndpoint> signals = new ArrayList<>();
    private final List<String> stun = new ArrayList<>();

    private FirstRunNodes() {
    }

    private static FirstRunNodes load() {
        InputStream stream = FirstRunNodes.class.getResourceAsStream(RESOURCE);
        if (stream != null) {
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return read(reader);
            } catch (IOException unreadable) {
                // A damaged snapshot leaves the original catalog intact
            }
        }
        return new FirstRunNodes();
    }

    static FirstRunNodes read(Reader reader) throws IOException {
        FirstRunNodes nodes = new FirstRunNodes();
        BufferedReader rows = new BufferedReader(reader);
        String line;
        while ((line = rows.readLine()) != null && nodes.positions.size() < NodeTimings.LIMIT) {
            if (line.isEmpty() || line.startsWith("#") || line.length() > 600) {
                continue;
            }
            String[] fields = line.split("\t", -1);
            if (fields.length != 2) continue;
            String type = fields[0];
            String address = fields[1];
            if (type.equals("stun")) {
                if (NodeCatalog.validStun(address) && address.equals(address.trim())
                        && nodes.positions.putIfAbsent("stun://" + address, nodes.positions.size()) == null) {
                    nodes.stun.add(address);
                }
            } else if (type.equals("relay")) {
                // The snapshot may rank trusted relays but cannot add any
                if (RelayPiping.HOST.equals(address) || IrohRelay.DEFAULT_SERVERS.contains(address)) {
                    nodes.positions.putIfAbsent(RelayCatalog.key(address), nodes.positions.size());
                }
            } else {
                SignalEndpoint node = SignalEndpoint.parse(type, address);
                if (node != null && nodes.positions.putIfAbsent(node.key, nodes.positions.size()) == null) {
                    nodes.signals.add(node);
                }
            }
        }
        return nodes;
    }

    NodeCatalog includeIn(NodeCatalog catalog) {
        return catalog.withAdditional(stun, signals);
    }

    boolean preferred(String key) {
        return positions.containsKey(key);
    }

    void order(List<String> keys) {
        // Stable sorting preserves the fallback order for ties and untested endpoints
        keys.sort(Comparator.comparingInt(key -> positions.getOrDefault(key, Integer.MAX_VALUE)));
    }
}
