package cn.gtemc.p2ponline.client;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.concurrent.atomic.AtomicReference;

final class LoginAttempt {
    private final int port;
    private final AtomicReference<Runnable> reader = new AtomicReference<>();
    private boolean sawReply;

    LoginAttempt(int port) {
        this.port = port;
    }

    boolean waiting() {
        return reader.get() == null;
    }

    // Runs on the network event loop or during a legacy Forge client tick
    boolean attach(SocketAddress remote, Runnable read) {
        if (!(remote instanceof InetSocketAddress)) return false;
        InetSocketAddress address = (InetSocketAddress) remote;
        return address.getPort() == port && address.getAddress() != null && address.getAddress().isLoopbackAddress()
                && reader.compareAndSet(null, read);
    }

    // Only completed TCP writes count as replies
    boolean finished(String state, long downloaded) {
        if ("READY".equals(state)) return false;
        if (!"CONNECTED".equals(state)) return true;
        if (downloaded == 0) return false;
        Runnable read = reader.getAndSet(null);
        if (read != null) {
            read.run();
            return true;
        }
        // Legacy Forge may expose the connection later in this tick
        if (sawReply) return true;
        sawReply = true;
        return false;
    }
}
