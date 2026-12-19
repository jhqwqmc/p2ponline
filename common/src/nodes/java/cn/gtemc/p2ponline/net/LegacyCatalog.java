package cn.gtemc.p2ponline.net;

import java.util.LinkedHashSet;
import java.util.Set;

final class LegacyCatalog {
    private LegacyCatalog() {
    }

    private static Set<SignalEndpoint> parseSockets(String type, String text) {
        Set<SignalEndpoint> entries = new LinkedHashSet<>();
        if (text == null || text.length() > 256 * 1024 || text.indexOf('\0') >= 0) {
            return entries;
        }
        for (String line : text.split("\\r\\n?|\\n")) {
            NodeCatalog.addSignal(entries, type, line.trim());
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

    static NodeCatalog parse(String stunText, String mqttMarkdown, String nostrText, String trackerText) {
        Set<SignalEndpoint> signals = new LinkedHashSet<>();
        for (String url : BrokerListing.parse(mqttMarkdown)) {
            String scheme = url.substring(0, url.indexOf(':'));
            NodeCatalog.addSignal(signals, scheme.startsWith("ws") ? "mqtt-" + scheme : scheme, url);
        }
        signals.addAll(parseSockets("nostr", nostrText));
        signals.addAll(parseSockets("webtorrent", trackerText));
        return new NodeCatalog(parseStun(stunText), signals);
    }
}
