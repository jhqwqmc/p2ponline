package cn.gtemc.p2ponline.net;

import cn.gtemc.p2ponline.net.NodeDirectory.Category;

import java.io.IOException;
import java.net.URL;
import java.nio.file.*;
import java.util.*;

public final class GenerateNodes {
    public static void main(String[] args) throws IOException {
        Path output = Paths.get(args[0]);
        Path previous = output.resolve("previous.json");
        NodeSnapshot last = Files.exists(previous) ? NodeSnapshot.parse(Files.readAllBytes(previous)) : null;
        Files.createDirectories(output);
        Path sources = Files.createTempDirectory(output, "sources-");
        int updated = LegacySources.refresh(sources);
        NodeCatalog catalog = LegacySources.load(sources);
        NodeSnapshot next = new NodeSnapshot();
        next.stun.addAll(catalog.stun);
        next.signals.addAll(catalog.signals);
        next.relays.addAll(LegacySources.relays(sources));
        if (last != null) restoreMissing(sources, last, next);

        Map<String, String> feeds = new LinkedHashMap<>();
        for (String url : EasyTierFeed.URLS) {
            try {
                feeds.put(url, NodeUpdates.utf8(NodeUpdates.download(new URL(url), EasyTierFeed.LIMIT)));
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
                case IROH: next.relays.addAll(last.relays); break;
                default:
                    SignalEndpoint.Kind kind = source == LegacySources.Source.MQTT ? SignalEndpoint.Kind.MQTT :
                            source == LegacySources.Source.NOSTR ? SignalEndpoint.Kind.NOSTR : SignalEndpoint.Kind.WEBTORRENT;
                    for (SignalEndpoint endpoint : last.signals) {
                        if (endpoint.kind == kind) next.signals.add(endpoint);
                    }
            }
        }
    }

    static int collect(Map<String, String> feeds, NodeSnapshot last, NodeSnapshot next) {
        Set<String> used = new HashSet<>();
        for (Category kind : Category.values()) {
            Set<String> nodes = next.easyTier.get(kind);
            Set<String> known = new LinkedHashSet<>(EasyTierDirectory.bundled(kind));
            if (last != null) known.addAll(last.easyTier.get(kind));
            Set<String> denied = new HashSet<>();
            boolean complete = true;
            for (String url : EasyTierFeed.URLS) {
                try {
                    EasyTierFeed feed = EasyTierFeed.read(url, feeds.get(url), kind, known);
                    nodes.addAll(feed.nodes);
                    denied.addAll(feed.denied);
                    denied.addAll(feed.overseas);
                    used.add(url);
                } catch (IOException unavailable) {
                    complete = false;
                }
            }
            if (kind == Category.RELAY) denied.add("tcp://" + EasyTierDirectory.DREAMLIFE);
            Set<String> ordered = new LinkedHashSet<>(EasyTierDirectory.bundled(kind));
            if (!complete && last != null && kind == Category.RELAY) ordered.retainAll(last.easyTier.get(kind));
            ordered.addAll(nodes);
            if (!complete && last != null) ordered.addAll(last.easyTier.get(kind));
            ordered.removeAll(denied);
            nodes.clear();
            ordered.stream().limit(EasyTierFeed.MAX_CANDIDATES).forEachOrdered(nodes::add);
        }
        return used.size();
    }
}
