package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.security.KeyPair;
import java.util.function.BiConsumer;

interface Relay extends AutoCloseable {
    void send(byte[] destination, byte[] payload) throws IOException;

    boolean isOpen();

    default boolean canProbe(byte[] destination) {
        return true;
    }

    default String statistics() {
        return "";
    }

    @Override
    void close();

    interface Factory {
        Relay connect(int index, KeyPair identity, BiConsumer<byte[], byte[]> receive) throws IOException;
    }
}
