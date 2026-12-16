package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class NodeCatalog {
    private static final Pattern NAME = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final Pattern SUFFIX = Pattern.compile("[a-z]{2,63}");
    private static final Pattern PRIVATE = Pattern.compile(
            "(?:^|\\.)(?:localhost|localdomain|local|lan|internal|intranet|home|corp|private|test|invalid|"
                    + "example|arpa|onion|alt|i2p|localtest\\.me|lvh\\.me|nip\\.io|sslip\\.io|xip\\.io)$");
    private static final Pattern PORT = Pattern.compile("[1-9][0-9]{0,4}");
    private static final Pattern OCTET = Pattern.compile("0|[1-9][0-9]{0,2}");
    // Bundled rows use unescaped ASCII
    // Match only endpoint fields or complete four-column rows to exclude metadata URLs
    private static final String STRING = "\"([^\"\\\\\\p{Cntrl}]*)\"";
    private static final Pattern ENDPOINT = Pattern.compile("\"endpoint\"\\s*:\\s*" + STRING);
    private static final Pattern SERVICE = Pattern.compile("\\[\\s*" + STRING + "\\s*,\\s*" + STRING
            + "\\s*,\\s*" + STRING + "\\s*,\\s*(?:" + STRING + "|null)\\s*\\]");
    private static NodeCatalog local;
    final List<String> stun;
    final List<SignalEndpoint> signals;

    NodeCatalog(Set<String> stun, Set<SignalEndpoint> endpoints) {
        this.stun = Collections.unmodifiableList(new ArrayList<>(stun));
        signals = Collections.unmodifiableList(new ArrayList<>(endpoints));
    }

    static synchronized NodeCatalog bundled() {
        // Report resource errors on each attempt without failing class initialization
        if (local == null) {
            local = load();
        }
        return local;
    }

    private static NodeCatalog load() {
        Set<String> stun = new LinkedHashSet<>();
        Set<SignalEndpoint> signals = new LinkedHashSet<>();
        Matcher endpoints = records("stun_nodes", "nodes", ENDPOINT);
        while (endpoints.find()) {
            addStun(stun, endpoints.group(1));
        }
        Matcher services = records("rendezvous", "services", SERVICE);
        while (services.find()) {
            String type = services.group(2);
            addSignal(signals, type, services.group(3));
            if (type.startsWith("mqtt")) {
                addSignal(signals, "mqtt-wss", services.group(4));
            }
        }
        if (stun.isEmpty() || signals.isEmpty()) {
            throw new IllegalStateException("Empty node snapshot");
        }
        return new NodeCatalog(stun, signals);
    }

    private static Matcher records(String resource, String array, Pattern pattern) {
        String file = "/p2ponline/nodes/" + resource + ".json";
        InputStream stream = NodeCatalog.class.getResourceAsStream(file);
        if (stream == null) throw new IllegalStateException("Missing " + file);
        StringBuilder json = new StringBuilder();
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            char[] buffer = new char[4096];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                json.append(buffer, 0, read);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + file, e);
        }
        Matcher header = Pattern.compile("\"" + array + "\"\\s*:\\s*\\[").matcher(json);
        int end = json.lastIndexOf("]");
        if (!header.find() || end < header.end()) {
            throw new IllegalStateException("Missing array in " + file);
        }
        return pattern.matcher(json).region(header.end(), end);
    }

    private static void addSignal(Set<SignalEndpoint> entries, String type, String url) {
        SignalEndpoint signal = SignalEndpoint.parse(type, url);
        if (signal != null) {
            entries.add(signal);
        }
    }

    static Set<SignalEndpoint> parseSockets(String type, String text) {
        Set<SignalEndpoint> entries = new LinkedHashSet<>();
        if (text == null || text.length() > 256 * 1024 || text.indexOf('\0') >= 0) {
            return entries;
        }
        int limit = type.equals("nostr") ? 4096 : 128;
        for (String line : text.split("\\r\\n?|\\n")) {
            addSignal(entries, type, line.trim());
            if (entries.size() == limit) break;
        }
        return entries;
    }

    static boolean validStun(String text) {
        return !parseStun(text).isEmpty();
    }

    private static Set<String> parseStun(String text) {
        Set<String> entries = new LinkedHashSet<>();
        if (text != null && text.length() <= 64 * 1024 && text.indexOf('\0') < 0) {
            for (String line : text.split("\\r\\n?|\\n")) {
                addStun(entries, line.trim());
            }
        }
        return entries;
    }

    static void addStun(Set<String> entries, String endpoint) {
        int colon = endpoint.indexOf(':');
        if (colon < 1 || endpoint.length() > 259) return;
        String host = endpoint.substring(0, colon).toLowerCase(Locale.ROOT);
        String port = endpoint.substring(colon + 1);
        if (validPort(port) && (domain(host) || publicIpv4(host))) {
            entries.add(host + ":" + port);
        }
    }

    static boolean validPort(String port) {
        return PORT.matcher(port).matches() && Integer.parseInt(port) <= 65535;
    }

    // Catalog parsing runs offline. Check the resolved IP again before connecting
    static boolean domain(String host) {
        if (host == null || host.length() > 253 || PRIVATE.matcher(host).find()) {
            return false;
        }
        String[] labels = host.split("\\.", -1);
        if (labels.length < 2 || !SUFFIX.matcher(labels[labels.length - 1]).matches()) return false;
        for (String label : labels) {
            if (!NAME.matcher(label).matches()) return false;
        }
        return true;
    }

    private static boolean publicIpv4(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) return false;
        int[] bytes = new int[4];
        for (int i = 0; i < parts.length; i++) {
            if (!OCTET.matcher(parts[i]).matches()) return false;
            bytes[i] = Integer.parseInt(parts[i]);
            if (bytes[i] > 255) return false;
        }
        int a = bytes[0];
        int b = bytes[1];
        int c = bytes[2];
        return a > 0 && a < 224 && a != 10 && a != 127
                && !(a == 100 && b >= 64 && b <= 127) && !(a == 169 && b == 254)
                && !(a == 172 && b >= 16 && b <= 31)
                && !(a == 192 && (b == 168 || b == 0 && (c == 0 || c == 2) || b == 88 && c == 99))
                && !(a == 198 && (b == 18 || b == 19 || b == 51 && c == 100))
                && !(a == 203 && b == 0 && c == 113);
    }

    NodeCatalog withAdditional(Collection<String> additionalStun, Collection<SignalEndpoint> additionalSignals) {
        if (additionalStun.isEmpty() && additionalSignals.isEmpty()) return this;
        Set<String> nextStun = new LinkedHashSet<>(stun);
        nextStun.addAll(additionalStun);
        Set<SignalEndpoint> next = new LinkedHashSet<>(signals);
        next.addAll(additionalSignals);
        if (nextStun.size() == stun.size() && next.size() == signals.size()) return this;
        return new NodeCatalog(nextStun, next);
    }

    NodeCatalog withUpdates(String stunText, String mqttMarkdown, String nostrText, String trackerText) {
        Set<String> nextStun = new LinkedHashSet<>(stun);
        nextStun.addAll(parseStun(stunText));
        Set<SignalEndpoint> next = new LinkedHashSet<>(signals);
        for (String url : BrokerListing.parse(mqttMarkdown)) {
            String scheme = url.substring(0, url.indexOf(':'));
            addSignal(next, scheme.startsWith("ws") ? "mqtt-" + scheme : scheme, url);
        }
        next.addAll(parseSockets("nostr", nostrText));
        next.addAll(parseSockets("webtorrent", trackerText));
        if (nextStun.size() == stun.size() && next.size() == signals.size()) return this;
        return new NodeCatalog(nextStun, next);
    }
}
