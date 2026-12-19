package cn.gtemc.p2ponline.net;

import java.util.LinkedHashSet;
import java.util.Set;

final class LegacyCatalog {
    private LegacyCatalog() {
    }

    static Set<SignalEndpoint> parseSockets(String type, String text) {
        Set<SignalEndpoint> entries = new LinkedHashSet<>();
        if (text == null || text.length() > 256 * 1024 || text.indexOf('\0') >= 0) {
            return entries;
        }
        int limit = type.equals("nostr") ? 4096 : 128;
        for (String line : text.split("\\r\\n?|\\n")) {
            NodeCatalog.addSignal(entries, type, line.trim());
            if (entries.size() == limit) break;
        }
        return entries;
    }

    private static Set<String> parseStun(String text) {
        Set<String> entries = new LinkedHashSet<>();
        if (text != null && text.length() <= 64 * 1024 && text.indexOf('\0') < 0) {
            for (String line : text.split("\\r\\n?|\\n")) {
                NodeCatalog.addStun(entries, line.trim());
            }
        }
        return entries;
    }

    static NodeCatalog withUpdates(NodeCatalog base, String stunText, String mqttMarkdown, String nostrText, String trackerText) {
        Set<String> nextStun = new LinkedHashSet<>(base.stun);
        nextStun.addAll(parseStun(stunText));
        Set<SignalEndpoint> next = new LinkedHashSet<>(base.signals);
        for (String url : BrokerListing.parse(mqttMarkdown)) {
            String scheme = url.substring(0, url.indexOf(':'));
            NodeCatalog.addSignal(next, scheme.startsWith("ws") ? "mqtt-" + scheme : scheme, url);
        }
        next.addAll(parseSockets("nostr", nostrText));
        next.addAll(parseSockets("webtorrent", trackerText));
        if (nextStun.size() == base.stun.size() && next.size() == base.signals.size()) return base;
        return new NodeCatalog(nextStun, next);
    }
}
