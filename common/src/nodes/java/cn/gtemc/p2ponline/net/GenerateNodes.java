package cn.gtemc.p2ponline.net;

import cn.gtemc.p2ponline.net.NodeDirectory.Category;

import java.io.IOException;
import java.net.URL;
import java.nio.file.*;
import java.util.*;

import static cn.gtemc.p2ponline.net.NodeDirectory.Category.*;

public final class GenerateNodes {
    private final NodeSnapshot manual;
    private final Set<String> denyRelay;

    GenerateNodes(NodeSnapshot manual, Set<String> denyRelay) {
        this.manual = manual;
        this.denyRelay = denyRelay;
    }

    static GenerateNodes withManualNodes() {
        // Some nodes found through search
        NodeSnapshot nodes = new NodeSnapshot();
        NodeCatalog.addSignal(nodes.signals, "mqtts", "mqtts://broker.emqx.io:8883");
        NodeCatalog.addSignal(nodes.signals, "mqtt-wss", "wss://broker.emqx.io:8084/mqtt");
        NodeCatalog.addSignal(nodes.signals, "mqtt", "mqtt://broker.emqx.io:1883");
        NodeCatalog.addSignal(nodes.signals, "mqtt-ws", "ws://broker.emqx.io:8083/mqtt");
        NodeCatalog.addSignal(nodes.signals, "peerjs", "wss://0.peerjs.com/peerjs");
        NodeCatalog.addSignal(nodes.signals, "ntfy", "https://ntfy.sh");
        Collections.addAll(nodes.relays, "aps1-1.relay.n0.iroh.link", "euc1-1.relay.n0.iroh.link",
                "use1-1.relay.n0.iroh.link", "usw1-1.relay.n0.iroh.link", "https://ppng.io");

        addEasyTier(nodes, "183.230.36.171:11010", SIGNAL, STUN, RELAY);
        addEasyTier(nodes, "easytier.weiai.org.cn:11010", SIGNAL, RELAY);
        addEasyTier(nodes, "225284.xyz:11010", SIGNAL, STUN, RELAY);
        addEasyTier(nodes, "sh.akkio.cc:33355", SIGNAL, STUN, RELAY);
        String discoveryOnly = "dreamlife.indevs.in:11010";
        addEasyTier(nodes, discoveryOnly, SIGNAL, STUN);
        return new GenerateNodes(nodes, Collections.singleton("tcp://" + discoveryOnly));
    }

    private static void addEasyTier(NodeSnapshot nodes, String endpoint, Category... categories) {
        for (Category kind : categories) {
            nodes.easyTier.get(kind).add((kind == STUN ? Stun.EASYTIER : "tcp://") + endpoint);
        }
    }

    public static void main(String[] args) throws IOException {
        withManualNodes().generate(Paths.get(args[0]), NodeUpdates::open);
    }

    void generate(Path output, NodeUpdates.Connection connection) throws IOException {
        NodeSnapshot last = Files.exists(output.resolve("previous.json"))
                ? NodeSnapshot.parse(NodeUpdates.readBytes(output, "previous.json", NodeSnapshot.LIMIT)) : null;
        Files.createDirectories(output);
        Path sources = Files.createTempDirectory(output, "sources-");
        int updated = LegacySources.refresh(sources, connection, 15_000, LegacySources.Source.values());
        NodeCatalog catalog = LegacySources.load(sources);
        NodeSnapshot next = new NodeSnapshot();
        next.stun.addAll(catalog.stun);
        next.signals.addAll(catalog.signals);
        next.relays.addAll(LegacySources.relays(sources));
        if (last != null) restoreMissing(sources, last, next);
        next.stun.addAll(manual.stun);
        next.signals.addAll(manual.signals);
        next.relays.addAll(manual.relays);

        Map<String, String> feeds = new LinkedHashMap<>();
        for (String url : EasyTierFeed.URLS) {
            try {
                feeds.put(url, NodeUpdates.utf8(NodeUpdates.download(new URL(url), EasyTierFeed.LIMIT, connection)));
            } catch (IOException unavailable) {
                NodeUpdates.checkInterrupted();
                System.err.println("Cannot read " + url + ": " + unavailable);
            }
        }
        updated += collect(feeds, last, next);
        if (updated == 0) throw new IOException("No public directories could be read");
        byte[] bytes = next.encode();
        NodeSnapshot.parse(bytes);
        NodeUpdates.save(output, "nodes.json", bytes);
        System.out.println("STUN " + next.stun.size() + ", signal " + next.signals.size() +
                ", relay " + next.relays.size() + ", EasyTier " + next.easyTier);
    }

    private static void restoreMissing(Path directory, NodeSnapshot last, NodeSnapshot next) {
        for (LegacySources.Source source : LegacySources.Source.values()) {
            if (Files.isRegularFile(directory.resolve(source.file))) continue;
            switch (source) {
                case STUN: next.stun.addAll(last.stun); break;
                case IROH:
                    last.relays.stream().filter(RelayCatalog::validHost).forEachOrdered(next.relays::add);
                    break;
                default:
                    SignalEndpoint.Kind kind = source == LegacySources.Source.MQTT ? SignalEndpoint.Kind.MQTT :
                            source == LegacySources.Source.NOSTR ? SignalEndpoint.Kind.NOSTR : SignalEndpoint.Kind.WEBTORRENT;
                    for (SignalEndpoint endpoint : last.signals) {
                        if (endpoint.kind == kind) next.signals.add(endpoint);
                    }
            }
        }
    }

    int collect(Map<String, String> feeds, NodeSnapshot last, NodeSnapshot next) {
        Set<String> used = new HashSet<>();
        for (Category kind : Category.values()) {
            Set<String> nodes = next.easyTier.get(kind);
            Set<String> denied = new HashSet<>();
            if (kind == Category.RELAY) denied.addAll(denyRelay);
            Set<String> known = manual.easyTier.get(kind);
            boolean complete = true;
            for (String url : EasyTierFeed.URLS) {
                try {
                    EasyTierFeed feed = EasyTierFeed.read(url, feeds.get(url), kind, known);
                    nodes.addAll(feed.nodes);
                    denied.addAll(feed.denied);
                    if (!feed.nodes.isEmpty() || !feed.denied.isEmpty()) used.add(url);
                } catch (IOException unavailable) {
                    complete = false;
                }
            }
            nodes.addAll(known);
            if (!complete && last != null) nodes.addAll(last.easyTier.get(kind));
            nodes.removeAll(denied);
        }
        return used.size();
    }
}
