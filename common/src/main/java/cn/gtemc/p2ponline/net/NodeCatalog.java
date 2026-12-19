package cn.gtemc.p2ponline.net;

import java.util.*;
import java.util.regex.Pattern;

final class NodeCatalog {
    private static final Pattern NAME = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final Pattern SUFFIX = Pattern.compile("[a-z]{2,63}");
    private static final Pattern PRIVATE = Pattern.compile(
            "(?:^|\\.)(?:localhost|localdomain|local|lan|internal|intranet|home|corp|private|test|invalid|"
                    + "example|arpa|onion|alt|i2p|localtest\\.me|lvh\\.me|nip\\.io|sslip\\.io|xip\\.io)$");
    private static final Pattern PORT = Pattern.compile("[1-9][0-9]{0,4}");
    private static final Pattern OCTET = Pattern.compile("0|[1-9][0-9]{0,2}");
    final List<String> stun;
    final List<SignalEndpoint> signals;

    NodeCatalog(Set<String> stun, Set<SignalEndpoint> endpoints) {
        this.stun = Collections.unmodifiableList(new ArrayList<>(stun));
        signals = Collections.unmodifiableList(new ArrayList<>(endpoints));
    }

    static void addSignal(Set<SignalEndpoint> entries, String type, String url) {
        SignalEndpoint signal = SignalEndpoint.parse(type, url);
        if (signal != null) {
            entries.add(signal);
        }
    }

    static boolean validStun(String text) {
        return text != null && validHostPort(text.toLowerCase(Locale.ROOT));
    }

    static void addStun(Set<String> entries, String endpoint) {
        String address = endpoint.toLowerCase(Locale.ROOT);
        if (validHostPort(address)) entries.add(address);
    }

    static boolean validHostPort(String endpoint) {
        int colon = endpoint.indexOf(':');
        if (colon < 1 || endpoint.length() > 259) return false;
        String host = endpoint.substring(0, colon);
        String port = endpoint.substring(colon + 1);
        return validPort(port) && (domain(host) || publicIpv4(host));
    }

    static boolean validPort(String port) {
        return PORT.matcher(port).matches() && Integer.parseInt(port) <= 65535;
    }

    // Host syntax only. DNS resolution happens at connection time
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
}
