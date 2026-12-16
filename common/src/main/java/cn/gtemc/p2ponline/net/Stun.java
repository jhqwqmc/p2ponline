package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.function.ObjLongConsumer;

final class Stun {
    private static final int MAX_CANDIDATES = 3;
    private static final long SERVER_TIMEOUT = TimeUnit.MILLISECONDS.toNanos(1500);
    private static final int COOKIE = 0x2112a442;
    private static final int MAPPED_ADDRESS = 0x0001;
    private static final int XOR_MAPPED_ADDRESS = 0x0020;

    private Stun() {
    }

    // Probe on the game socket to reuse the same UDP mapping for peer traffic
    static Optional<InetSocketAddress> probe(DatagramSocket socket) {
        return probe(socket, NodeDirectory.stunCandidates(), Stun::resolve, NodeDirectory::measured);
    }

    static Optional<InetSocketAddress> probe(DatagramSocket socket, List<String> servers, Resolver resolver,
                                             ObjLongConsumer<String> measured) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(2900);
        int count = Math.min(MAX_CANDIDATES, servers.size());
        for (int i = 0; i < count; i++) {
            long now = System.nanoTime();
            if (now >= deadline || socket.isClosed() || Thread.currentThread().isInterrupted()) {
                break;
            }
            // Reserve half of the remaining budget for fallback nodes
            long budget = Math.min(SERVER_TIMEOUT, (deadline - now) / Math.min(2, count - i));
            String server = servers.get(i);
            Optional<InetSocketAddress> result = tryServer(socket, () -> resolver.resolve(server), now + budget);
            record(measured, server, now, result.isPresent());
            if (result.isPresent()) {
                return result;
            }
        }
        return Optional.empty();
    }

    static boolean test(String hostPort) {
        try (DatagramSocket socket = new DatagramSocket()) {
            return test(socket, () -> resolve(hostPort));
        } catch (IOException | SecurityException ignored) {
            return false;
        }
    }

    // Measure one attempt on a separate socket to avoid consuming room traffic
    static boolean test(DatagramSocket socket, Callable<InetSocketAddress> resolver) {
        return tryServer(socket, resolver, System.nanoTime() + SERVER_TIMEOUT, false).isPresent();
    }

    private static void record(ObjLongConsumer<String> measured, String server, long start, boolean success) {
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        measured.accept("stun://" + server, success ? Math.max(1, elapsed) : -1);
    }

    static InetSocketAddress resolve(String server) throws UnknownHostException {
        String[] parts = server.split(":", -1);
        if (parts.length != 2 || parts[0].trim().isEmpty()) {
            throw new IllegalArgumentException("Expected STUN host:port");
        }
        int port = Integer.parseInt(parts[1]);
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("Invalid STUN port");
        }
        for (InetAddress address : InetAddress.getAllByName(parts[0])) {
            if (publicServer(address)) {
                return new InetSocketAddress(address, port);
            }
        }
        throw new UnknownHostException("No public IPv4 STUN server address");
    }

    private static boolean publicServer(InetAddress address) {
        if (!(address instanceof Inet4Address) || !Invite.usable(address)) return false;
        // Exclude documentation, special protocol assignments and deprecated 6to4 anycast
        String ip = address.getHostAddress();
        return !ip.startsWith("192.0.0.") && !ip.startsWith("192.0.2.") && !ip.startsWith("192.88.99.")
                && !ip.startsWith("198.51.100.") && !ip.startsWith("203.0.113.");
    }

    static Optional<InetSocketAddress> tryServer(DatagramSocket socket, Callable<InetSocketAddress> resolver,
                                                 long deadline) {
        return tryServer(socket, resolver, deadline, true);
    }

    private static Optional<InetSocketAddress> tryServer(DatagramSocket socket, Callable<InetSocketAddress> resolver,
                                                         long deadline, boolean retry) {
        // Socket timeouts exclude DNS and initial secure random seeding
        FutureTask<DatagramPacket> prepare = new FutureTask<>(() -> {
            InetSocketAddress server = resolver.call();
            byte[] request = ByteBuffer.allocate(20).putInt(0x00010000).putInt(COOKIE).put(Invite.random(12)).array();
            return new DatagramPacket(request, request.length, server);
        });
        try {
            Thread worker = new Thread(prepare, "P2P STUN DNS");
            worker.setDaemon(true);
            worker.start();
            DatagramPacket query = prepare.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            int originalTimeout = socket.getSoTimeout();
            try {
                return binding(socket, query, deadline, retry);
            } finally {
                socket.setSoTimeout(originalTimeout);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (IOException | ExecutionException | TimeoutException | RuntimeException ignored) {
            return Optional.empty();
        } finally {
            prepare.cancel(true);
        }
    }

    private static Optional<InetSocketAddress> binding(DatagramSocket socket, DatagramPacket query,
                                                       long deadline, boolean retry) throws IOException {
        // Truncation breaks the required four-byte alignment
        DatagramPacket reply = new DatagramPacket(new byte[1501], 1501);

        // Reuse the transaction ID because slow DNS can leave less than one retry interval
        for (int remaining = retry ? 2 : 1; remaining > 0 && System.nanoTime() < deadline; remaining--) {
            socket.send(query);
            long now = System.nanoTime();
            long until = remaining == 1 ? deadline : Math.min(deadline, now + retryDelay(deadline - now));
            for (long left; (left = until - System.nanoTime()) > 0; ) {
                socket.setSoTimeout((int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(left)));
                reply.setLength(reply.getData().length);
                try {
                    socket.receive(reply);
                } catch (SocketTimeoutException expired) {
                    break;
                }
                if (query.getSocketAddress().equals(reply.getSocketAddress())) {
                    Optional<InetSocketAddress> mapped = parse(reply, query.getData());
                    if (mapped.isPresent()) {
                        return mapped;
                    }
                }
            }
        }
        return Optional.empty();
    }

    static long retryDelay(long remainingNanos) {
        return Math.min(TimeUnit.MILLISECONDS.toNanos(500),
                Math.max(TimeUnit.MILLISECONDS.toNanos(100), remainingNanos / 2));
    }

    private static Optional<InetSocketAddress> parse(DatagramPacket reply, byte[] request) throws UnknownHostException {
        int size = reply.getLength();
        ByteBuffer data = ByteBuffer.wrap(reply.getData(), 0, size);
        if (size < 20 || size % 4 != 0 || data.getShort() != 0x0101
                || Short.toUnsignedInt(data.getShort()) != size - 20) {
            return Optional.empty();
        }
        // The response must echo the cookie and the entire transaction ID
        for (int i = 4; i < 20; i++) {
            if (data.get() != request[i]) {
                return Optional.empty();
            }
        }

        InetSocketAddress mapped = null;
        while (data.hasRemaining()) {
            int type = Short.toUnsignedInt(data.getShort());
            int length = Short.toUnsignedInt(data.getShort());
            int next = data.position() + ((length + 3) & ~3); // Attributes are padded to four bytes
            if (next > size) {
                return Optional.empty();
            }
            if (type == XOR_MAPPED_ADDRESS || (type == MAPPED_ADDRESS && mapped == null)) {
                if (length != 8 || (data.getShort() & 0xff) != 1) {
                    return Optional.empty();
                }
                int mask = type == XOR_MAPPED_ADDRESS ? COOKIE : 0;
                int port = Short.toUnsignedInt(data.getShort()) ^ (mask >>> 16);
                int ip = data.getInt() ^ mask;
                InetAddress address = InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(ip).array());
                if (port == 0 || !Invite.usable(address)) {
                    return Optional.empty();
                }
                mapped = new InetSocketAddress(address, port);
            }
            data.position(next);
        }
        return Optional.ofNullable(mapped);
    }

    interface Resolver {
        InetSocketAddress resolve(String server) throws UnknownHostException;
    }
}
