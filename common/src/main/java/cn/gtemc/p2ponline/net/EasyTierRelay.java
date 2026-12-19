package cn.gtemc.p2ponline.net;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class EasyTierRelay implements Relay {
    interface Inbox {
        void accept(byte[] sender, byte[] message, Consumer<byte[]> reply);
    }

    private static final int ID_SIZE = 32;
    private static final int CONNECT_MS = 4500;
    private static final int IDLE_MS = 20000;
    private static final long WRITE_TIMEOUT = TimeUnit.SECONDS.toNanos(8);
    private final Socket socket = new Socket(Proxy.NO_PROXY);
    private final LinkedBlockingDeque<byte[]> queue = new LinkedBlockingDeque<>(256);
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicLong dropped = new AtomicLong();
    private final byte[] local;
    private final int owner;
    private final int peer;
    private final String domain;
    private final BiConsumer<byte[], byte[]> receive;
    private final Inbox inbox;
    private volatile long query;
    private volatile long sent;
    private volatile long writing;
    private volatile long lastRead;

    private EasyTierRelay(byte[] local, int owner, boolean host, String domain,
                          BiConsumer<byte[], byte[]> receive, Inbox inbox) {
        this.local = local.clone();
        this.owner = owner;
        this.peer = host ? owner : guestId(local);
        this.domain = domain;
        this.receive = receive;
        this.inbox = inbox;
    }

    // The high bit distinguishes guests from hosts
    private static int guestId(byte[] id) {
        return ByteBuffer.wrap(id).getInt() | Integer.MIN_VALUE;
    }

    static EasyTierRelay connect(String endpoint, SignalSocket.AddressPolicy allowed, String code,
                                 boolean host, byte[] local, BiConsumer<byte[], byte[]> receive, Inbox inbox) throws IOException {
        if (!RoomCode.valid(code) || local.length != ID_SIZE) throw new IOException("Missing EasyTier room");
        byte[] network;
        byte[] digest;
        try {
            network = RoomCode.derive("easytier-network", code);
            digest = RoomCode.derive("easytier-membership", code);
        } catch (GeneralSecurityException e) {
            throw new IOException("Cannot derive EasyTier room", e);
        }
        String name = "p2ponline-" + Invite.base64(Arrays.copyOf(network, 16));
        int owner = (ByteBuffer.wrap(network).getInt(16) & Integer.MAX_VALUE) | 1;
        EasyTierRelay client = new EasyTierRelay(local, owner, host, name, receive, inbox);
        boolean connected = false;
        try {
            client.open(URI.create(endpoint), allowed, digest);
            connected = true;
            return client;
        } finally {
            if (!connected) client.close();
        }
    }

    private void open(URI endpoint, SignalSocket.AddressPolicy allowed, byte[] digest) throws IOException {
        InetSocketAddress address = null;
        for (InetAddress candidate : InetAddress.getAllByName(endpoint.getHost())) {
            if (allowed.allows(candidate)) {
                address = new InetSocketAddress(candidate, endpoint.getPort());
                break;
            }
        }
        if (address == null) throw new IOException("Disallowed EasyTier address");
        socket.connect(address, CONNECT_MS);
        socket.setSoTimeout(CONNECT_MS);
        socket.setTcpNoDelay(true);
        OutputStream out = socket.getOutputStream();
        DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        out.write(EasyTierWire.handshake(peer, domain, digest));
        int server = EasyTierWire.serverId(EasyTierWire.read(in), peer);
        socket.setSoTimeout(IDLE_MS);
        lastRead = System.nanoTime();
        Routes.worker("easytier-reader", () -> readLoop(in, server));
        Routes.worker("easytier-writer", () -> writeLoop(out, server));
    }

    private void readLoop(DataInputStream in, int server) {
        try {
            while (!closed.get()) {
                EasyTierWire.Packet packet = EasyTierWire.read(in);
                lastRead = System.nanoTime();
                if (packet.type == EasyTierWire.PING && packet.from == server && packet.to == peer
                        && packet.payload.length == 4) {
                    if (!queue.offerFirst(EasyTierWire.pong(packet))) break;
                } else if (packet.to != peer || packet.flags != 0 || packet.from == server) {
                    continue;
                } else if (packet.type == EasyTierWire.DATA && receive != null) {
                    byte[] bytes = packet.payload;
                    if (bytes.length <= ID_SIZE || bytes.length > ID_SIZE + Routes.MTU) continue;
                    if (packet.from != (peer == owner ? guestId(bytes) : owner)) continue;
                    receive.accept(Arrays.copyOf(bytes, ID_SIZE), Arrays.copyOfRange(bytes, ID_SIZE, bytes.length));
                } else if (inbox != null && packet.type == (peer == owner ? EasyTierRpc.REQUEST : EasyTierRpc.RESPONSE)) {
                    try {
                        receiveSignal(packet);
                    } catch (IOException unrelated) {
                    }
                }
            }
        } catch (IOException | RuntimeException disconnected) {
        } finally {
            close();
        }
    }

    void signal(byte[] packet) throws IOException {
        if (peer == owner || inbox == null || packet.length == 0) return;
        boolean resolve = packet[0] == RoomCode.QUERY;
        if (!resolve && packet[0] != Wire.HELLO) return;
        long now = System.nanoTime();
        if (sent != 0 && resolve == (query != 0) && now - sent < TimeUnit.MILLISECONDS.toNanos(500)) return;
        long transaction = resolve && query != 0 && now - sent < TimeUnit.SECONDS.toNanos(3)
                ? query : (Invite.RANDOM.nextLong() & Long.MAX_VALUE) | 1;
        query = resolve ? transaction : 0;
        sent = now;
        enqueue(EasyTierRpc.frame(peer, owner, domain, transaction, true, wrap(packet)));
    }

    private void receiveSignal(EasyTierWire.Packet packet) throws IOException {
        EasyTierRpc.Message rpc = EasyTierRpc.decode(packet, domain);
        if (rpc.body.length == 0) return; // Offer acknowledgement
        int from = packet.from;
        if (peer == owner) {
            if (from != guestId(rpc.body)) return;
        } else if (from != owner || rpc.transaction != query
                || System.nanoTime() - sent > TimeUnit.SECONDS.toNanos(3)) {
            return;
        }
        // The query stays pending until Room authenticates the answer
        inbox.accept(Arrays.copyOf(rpc.body, ID_SIZE), Arrays.copyOfRange(rpc.body, ID_SIZE, rpc.body.length),
                response -> {
                    if (peer != owner || !isOpen()) return;
                    try {
                        byte[] body = response.length == 0 ? response : wrap(response);
                        enqueue(EasyTierRpc.frame(peer, from, domain, rpc.transaction, false, body));
                    } catch (IOException ignored) {
                    }
                });
    }

    private byte[] wrap(byte[] packet) {
        return ByteBuffer.allocate(ID_SIZE + packet.length).put(local).put(packet).array();
    }

    private void writeLoop(OutputStream out, int server) {
        try {
            while (!closed.get()) {
                byte[] frame = queue.pollFirst(6, TimeUnit.SECONDS);
                if (closed.get()) return;
                if (frame == null) {
                    frame = EasyTierWire.frame(peer, server, EasyTierWire.PING, Invite.random(4));
                }
                writing = System.nanoTime();
                out.write(frame);
                writing = 0;
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
        } catch (IOException disconnected) {
        } finally {
            close();
        }
    }

    @Override
    public void send(byte[] destination, byte[] payload) throws IOException {
        if (receive == null || destination.length != ID_SIZE || payload.length == 0 || payload.length > Routes.MTU) {
            throw new IOException("Invalid EasyTier send");
        }
        int to = peer == owner ? guestId(destination) : owner;
        enqueue(EasyTierWire.frame(peer, to, EasyTierWire.DATA, wrap(payload)));
    }

    private void enqueue(byte[] frame) throws IOException {
        if (!isOpen()) throw new IOException("EasyTier relay closed");
        if (!queue.offerLast(frame)) {
            dropped.incrementAndGet();
            throw new IOException("EasyTier send queue full");
        }
    }

    @Override
    public boolean isOpen() {
        long start = writing;
        long now = System.nanoTime();
        return !closed.get() && now - lastRead < TimeUnit.MILLISECONDS.toNanos(IDLE_MS)
                && (start == 0 || now - start < WRITE_TIMEOUT);
    }

    @Override
    public String statistics() {
        return " protocol=EasyTier relayQueue=" + queue.size() + " relayDrops=" + dropped.get();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        queue.clear();
        queue.offerFirst(new byte[0]);
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    static boolean probe(String endpoint, SignalSocket.AddressPolicy allowed) throws IOException {
        String code = RoomCode.generate();
        byte[] host = Invite.random(ID_SIZE);
        byte[] guest = Invite.random(ID_SIZE);
        byte[] nonce = Invite.random(32);
        CountDownLatch request = new CountDownLatch(1);
        CountDownLatch reply = new CountDownLatch(1);
        try (EasyTierRelay a = connect(endpoint, allowed, code, true, host, (sender, bytes) -> {
            if (Arrays.equals(sender, guest) && Arrays.equals(bytes, nonce)) request.countDown();
        }, null); EasyTierRelay b = connect(endpoint, allowed, code, false, guest, (sender, bytes) -> {
            if (Arrays.equals(sender, host) && Arrays.equals(bytes, nonce)) reply.countDown();
        }, null)) {
            b.send(host, nonce);
            if (!request.await(2, TimeUnit.SECONDS)) return false;
            a.send(guest, nonce);
            return reply.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("EasyTier probe interrupted");
        }
    }

    static boolean probeSignal(String endpoint, SignalSocket.AddressPolicy allowed) throws IOException {
        String code = RoomCode.generate();
        byte[] host = Invite.random(ID_SIZE);
        byte[] guest = Invite.random(ID_SIZE);
        CountDownLatch reply = new CountDownLatch(1);
        try {
            RoomCode room = new RoomCode(code);
            byte[] request = room.query(guest);
            byte[] answer = room.answer(guest, request, new Invite(host, Invite.random(16), Collections.emptyList()));
            try (EasyTierRelay a = connect(endpoint, allowed, code, true, host, null, (sender, bytes, respond) -> {
                if (Arrays.equals(sender, guest) && Arrays.equals(bytes, request)) respond.accept(answer);
            }); EasyTierRelay b = connect(endpoint, allowed, code, false, guest, null, (sender, bytes, respond) -> {
                if (Arrays.equals(sender, host) && Arrays.equals(bytes, answer)) reply.countDown();
            })) {
                b.signal(request);
                return a.isOpen() && reply.await(3, TimeUnit.SECONDS);
            }
        } catch (GeneralSecurityException e) {
            throw new IOException("Cannot create EasyTier signal probe", e);
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("EasyTier signal probe interrupted");
        }
    }
}
