package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.security.KeyPair;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

final class RelayCatalog {
    static final int MAX_IROH = 8;
    static final int MAX_EASYTIER = 4;
    static final List<String> EASYTIER = Collections.unmodifiableList(Arrays.asList(
            "tcp://183.230.36.171:11010", "tcp://easytier.weiai.org.cn:11010", "tcp://225284.xyz:11010",
            "tcp://" + EasyTierDirectory.AKKIO));
    private static final Pattern REGION = Pattern.compile("[a-z]{2,8}[0-9]{1,2}-[1-9][0-9]{0,2}\\.relay\\.n0\\.iroh\\.link");

    private RelayCatalog() {
    }

    static boolean validHost(String host) {
        return host != null && REGION.matcher(host).matches();
    }

    static boolean easyTier(String host) {
        return host.startsWith("tcp://");
    }

    static String protocol(String host) {
        if (easyTier(host)) return "EasyTier";
        return RelayPiping.HOST.equals(host) ? "Piping" : "iroh";
    }

    static String key(String host) {
        if (easyTier(host)) return "easytier+" + host;
        return RelayPiping.HOST.equals(host) ? "https://" + host + ":443/" : "wss://" + host + ":443/relay";
    }

    static boolean probe(String host) throws IOException {
        if (easyTier(host)) return EasyTierRelay.probe(host, SignalSocket.PUBLIC);
        if (RelayPiping.HOST.equals(host)) return RelayPiping.probe();
        try (Relay client = IrohRelay.connect(host, IrohRelay.identity(), (from, data) -> {
        })) {
            return client.isOpen();
        }
    }

    static Relay connect(String host, KeyPair identity, BiConsumer<byte[], byte[]> receive) throws IOException {
        return RelayPiping.HOST.equals(host)
                ? RelayPiping.connect(identity, receive)
                : IrohRelay.connect(host, identity, receive);
    }
}
