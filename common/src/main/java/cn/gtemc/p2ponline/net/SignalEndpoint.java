package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

import static cn.gtemc.p2ponline.net.SignalSocket.PUBLIC;

final class SignalEndpoint {
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9._~-]+");
    final Kind kind;
    final String url;
    final String key;
    final String protocol;
    final String endpoint;
    final String host;
    final boolean plaintext;

    private SignalEndpoint(Kind kind, String url, String protocol) {
        this.kind = kind;
        this.url = url;
        this.protocol = protocol;
        URI uri = URI.create(url);
        host = uri.getHost();
        String scheme = uri.getScheme();
        plaintext = scheme.equals("ws") || scheme.equals("mqtt");
        int port = uri.getPort() == -1 ? (plaintext ? 80 : 443) : uri.getPort();
        String path = uri.getRawPath();
        endpoint = host + ":" + port + (path.equals("/") ? "" : path);
        // Preserve MQTT keys while keeping other protocols on the same host separate
        key = kind == Kind.EASYTIER ? "easytier+rpc://" + endpoint :
                kind == Kind.MQTT ? url : kind.name().toLowerCase(Locale.ROOT) + "+" + scheme
                + "://" + host + ":" + port + (path.isEmpty() ? "/" : path);
    }

    static SignalEndpoint easyTier(String address) {
        if (!RelayCatalog.easyTier(address) || !NodeCatalog.validHostPort(address.substring(6))) {
            throw new IllegalArgumentException("Invalid EasyTier signal address");
        }
        return new SignalEndpoint(Kind.EASYTIER, address, "EasyTier");
    }

    static SignalEndpoint parse(String type, String value) {
        if (value == null || value.length() > 512) return null;
        try {
            URI uri = URI.create(value);
            if (uri.getHost() == null || uri.getScheme() == null || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                return null;
            }
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            String authority = host + (port == -1 ? "" : ":" + port);
            if (!NodeCatalog.domain(host) || !authority.equalsIgnoreCase(uri.getRawAuthority())
                    || port == 0 || port > 65535) {
                return null;
            }
            String path = uri.getRawPath();
            if (!path.isEmpty() && !path.equals("/")) {
                String segments = path.substring(1, path.endsWith("/") ? path.length() - 1 : path.length());
                for (String segment : segments.split("/", -1)) {
                    if (!SEGMENT.matcher(segment).matches() || segment.equals("..") || segment.equals(".")) {
                        return null;
                    }
                }
            }
            if (type.equals("mqtts") || type.equals("mqtt")) {
                return port > 0 && path.isEmpty() && type.equals(scheme)
                        ? new SignalEndpoint(Kind.MQTT, scheme + "://" + authority, type.toUpperCase(Locale.ROOT)) : null;
            }
            if (type.equals("ntfy")) {
                if (!scheme.equals("https") || !host.equals("ntfy.sh") || port != -1 && port != 443 ||
                        !path.isEmpty() && !path.equals("/")) {
                    return null;
                }
                return new SignalEndpoint(Kind.NTFY, "https://ntfy.sh", "ntfy");
            }
            boolean tls = scheme.equals("wss");
            if (!tls && !scheme.equals("ws")) return null;
            int standard = tls ? 443 : 80;
            if (type.equals("mqtt-" + scheme)) {
                String url = scheme + "://" + host + ":" + (port == -1 ? standard : port)
                        + (path.isEmpty() ? "/" : path);
                return new SignalEndpoint(Kind.MQTT, url, tls ? "MQTT/WSS" : "MQTT/WS");
            }
            String url = scheme + "://" + (port == standard ? host : authority) + ("/".equals(path) ? "" : path);
            if (type.equals("nostr")) {
                return new SignalEndpoint(Kind.NOSTR, url, tls ? "Nostr" : "Nostr/WS");
            }
            if (tls && type.equals("peerjs")) {
                return new SignalEndpoint(Kind.PEERJS, url, "PeerJS");
            }
            if (tls && type.equals("webtorrent")) {
                return new SignalEndpoint(Kind.WEBTORRENT, url, "WebTorrent");
            }
        } catch (IllegalArgumentException invalid) {
            // Other rows remain usable
        }
        return null;
    }

    Signal connect(String topic, boolean hostRoom, BiConsumer<String, byte[]> receive) throws IOException {
        switch (kind) {
            case MQTT:
                return MqttSignal.connect(url, topic, receive, PUBLIC);
            case NOSTR:
                return NostrSignal.connect(url, topic, hostRoom, receive, PUBLIC);
            case NTFY:
                return NtfySignal.connect(url, topic, hostRoom, receive);
            case PEERJS:
                return new PeerJsSignal(topic, hostRoom, receive).start(url, PUBLIC);
            case WEBTORRENT:
                return new WebTorrentSignal(topic, hostRoom, receive).start(url, PUBLIC);
            default:
                throw new AssertionError(kind);
        }
    }

    void probe() throws IOException {
        switch (kind) {
            case EASYTIER:
                if (!EasyTierRelay.probeSignal(url, PUBLIC)) {
                    throw new IOException("EasyTier discovery unavailable");
                }
                break;
            case MQTT:
                try (Signal client = connect(RoomSignals.topic(Invite.random(32)), false, (t, b) -> {
                })) {
                    if (!client.isOpen()) {
                        throw new IOException("MQTT subscription rejected");
                    }
                }
                break;
            case NOSTR:
                NostrSignal.probe(url, PUBLIC);
                break;
            case NTFY:
                NtfySignal.probe(url);
                break;
            case PEERJS:
                PeerJsSignal.probe(url, PUBLIC);
                break;
            case WEBTORRENT:
                WebTorrentSignal.probe(url, PUBLIC);
                break;
            default:
                throw new AssertionError(kind);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SignalEndpoint && key.equals(((SignalEndpoint) other).key);
    }

    @Override
    public int hashCode() {
        return key.hashCode();
    }

    enum Kind {
        MQTT, NOSTR, NTFY, PEERJS, WEBTORRENT, EASYTIER
    }
}
