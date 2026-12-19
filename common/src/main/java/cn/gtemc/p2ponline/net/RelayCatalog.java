package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.security.KeyPair;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

final class RelayCatalog {
    private static final Pattern REGION = Pattern.compile("[a-z]{2,8}[0-9]{1,2}-[1-9][0-9]{0,2}\\.relay\\.n0\\.iroh\\.link");

    private RelayCatalog() {
    }

    static boolean validHost(String host) {
        return host != null && REGION.matcher(host).matches();
    }

    static boolean easyTier(String host) {
        return host.startsWith("tcp://");
    }

    static boolean piping(String host) {
        return host.startsWith("https://");
    }

    static boolean validPiping(String host) {
        return host != null && piping(host) && NodeCatalog.domain(host.substring(8));
    }

    static String endpoint(String host) {
        if (easyTier(host)) return host.substring(6);
        return piping(host) ? host.substring(8) : host;
    }

    static String protocol(String host) {
        if (easyTier(host)) return "EasyTier";
        return piping(host) ? "Piping" : "iroh";
    }

    static String key(String host) {
        if (easyTier(host)) return "easytier+" + host;
        return piping(host) ? host + ":443/" : "wss://" + host + ":443/relay";
    }

    static boolean probe(String host) throws IOException {
        if (easyTier(host)) return EasyTierRelay.probe(host, SignalSocket.PUBLIC);
        if (piping(host)) return RelayPiping.probe(host);
        try (Relay client = IrohRelay.connect(host, IrohRelay.identity(), (from, data) -> {
        })) {
            return client.isOpen();
        }
    }

    static Relay connect(String host, KeyPair identity, BiConsumer<byte[], byte[]> receive) throws IOException {
        return piping(host)
                ? RelayPiping.connect(host, identity, receive)
                : IrohRelay.connect(host, identity, receive);
    }
}
