package cn.gtemc.p2ponline.net;

import com.neovisionaries.ws.client.*;
import net.i2p.crypto.eddsa.EdDSAEngine;
import net.i2p.crypto.eddsa.EdDSAPrivateKey;
import net.i2p.crypto.eddsa.EdDSAPublicKey;
import net.i2p.crypto.eddsa.KeyPairGenerator;

import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class IrohRelay implements Relay {
    // Relay indexes refer to the room's local snapshot
    static final List<String> DEFAULT_SERVERS = Collections.unmodifiableList(Arrays.asList(
            "aps1-1.relay.n0.iroh.link", "euc1-1.relay.n0.iroh.link",
            "use1-1.relay.n0.iroh.link", "usw1-1.relay.n0.iroh.link"));
    static final List<String> SERVERS = configuredServers(System.getProperty("p2ponline.relays", ""));
    // iroh-relay 1.7, src/protos/{handshake,relay,common}.rs
    private static final String V3 = "iroh-relay-v3";
    private static final String V2 = "iroh-relay-v2";
    private static final int MAX_FRAME = 65536;
    private static final int DATAGRAM_HEADER = 34;
    private static final long PING_NANOS = TimeUnit.SECONDS.toNanos(15);
    // Each BLAKE3 derive_key stage fits in one block
    // https://github.com/C2SP/C2SP/blob/main/BLAKE3.md
    private static final int[] IV = {
            0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
            0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19
    };
    private static final int[] PERMUTATION = {2, 6, 3, 10, 7, 0, 4, 13, 1, 11, 12, 5, 9, 14, 15, 8};
    private final String host;
    // The room authenticates and decrypts peer data after delivery
    private final BiConsumer<byte[], byte[]> onPacket;
    private final CompletableFuture<Void> authenticated = new CompletableFuture<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final LinkedBlockingDeque<byte[]> outgoing = new LinkedBlockingDeque<>(256);
    private final AtomicLong queueDrops = new AtomicLong();
    private final Semaphore sent = new Semaphore(0);
    private final Thread writer;
    private volatile int rateLimits;
    private volatile WebSocket socket;
    private volatile long lastReceived;
    private Consumer<byte[]> write;
    private boolean bound;
    private KeyPair identity;
    private int fragmentBytes;

    IrohRelay(String host, KeyPair identity, BiConsumer<byte[], byte[]> onPacket) throws IOException {
        if (!validHost(host)) throw new IOException("Invalid iroh relay hostname");
        if (!(identity.getPublic() instanceof EdDSAPublicKey)
                || !(identity.getPrivate() instanceof EdDSAPrivateKey) || publicId(identity).length != 32) {
            throw new IOException("Relay identity must be an Ed25519 key pair");
        }
        this.host = host;
        this.identity = identity;
        this.onPacket = Objects.requireNonNull(onPacket);
        writer = new Thread(this::writeLoop, "p2ponline-relay-writer");
        writer.setDaemon(true);
    }

    static KeyPair identity() {
        return new KeyPairGenerator().generateKeyPair();
    }

    static byte[] publicId(KeyPair identity) {
        return ((EdDSAPublicKey) identity.getPublic()).getAbyte().clone();
    }

    static List<String> configuredServers(String settings) {
        if (settings.length() > RelayCatalog.MAX_IROH * 50 || settings.trim().isEmpty()) {
            return DEFAULT_SERVERS;
        }
        String[] names = settings.split(",", -1);
        if (names.length > RelayCatalog.MAX_IROH) return DEFAULT_SERVERS;
        for (int i = 0; i < names.length; i++) {
            names[i] = names[i].trim().toLowerCase(Locale.ROOT);
            if (!validHost(names[i])) return DEFAULT_SERVERS;
            for (int j = 0; j < i; j++) {
                if (names[j].equals(names[i])) return DEFAULT_SERVERS;
            }
        }
        return Collections.unmodifiableList(Arrays.asList(names));
    }

    private static boolean validHost(String host) {
        // One BLAKE3 block must fit a 16-byte challenge and "https://<host>/"
        return host != null && host.length() <= 39 && NodeCatalog.domain(host);
    }

    static IrohRelay connect(String host, KeyPair identity, BiConsumer<byte[], byte[]> onPacket)
            throws IOException {
        IrohRelay relay = new IrohRelay(host, identity, onPacket);
        boolean connected = false;
        boolean interrupted = false;
        try {
            WebSocketFactory factory = new WebSocketFactory().setVerifyHostname(true)
                    .setServerName(relay.host).setConnectionTimeout(6000).setSocketTimeout(45000);
            configureProxy(factory, ProxySelector.getDefault(), relay.host);
            relay.socket = factory.createSocket("wss://" + relay.host + "/relay")
                    .addProtocol(V3).addProtocol(V2).addListener(relay.new Listener());
            relay.socket.connectAsynchronously();
            relay.authenticated.get(10, TimeUnit.SECONDS);
            if (!relay.isOpen()) {
                throw new IOException("Relay disconnected during authentication");
            }
            // Avoid delaying small game frames and acknowledgements
            try {
                relay.socket.getSocket().setTcpNoDelay(true);
            } catch (java.net.SocketException ignored) {
                // Optional on a proxied socket
            }
            connected = true;
            return relay;
        } catch (InterruptedException e) {
            interrupted = true;
            throw new IOException("Interrupted connecting to relay", e);
        } catch (TimeoutException e) {
            throw new IOException("Timed out connecting to " + relay.host, e);
        } catch (ExecutionException | RuntimeException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new IOException("Cannot connect to " + relay.host + " (" + cause + ")", cause);
        } finally {
            try {
                if (!connected) {
                    relay.close();
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    static void configureProxy(WebSocketFactory factory, ProxySelector selector, String host) {
        if (selector == null) return;
        // The JVM uses HTTPS URIs to select CONNECT proxies and apply exclusions
        for (Proxy proxy : selector.select(URI.create("https://" + host + "/relay"))) {
            if (proxy.type() == Proxy.Type.DIRECT) return;
            if (proxy.type() == Proxy.Type.HTTP && proxy.address() instanceof InetSocketAddress) {
                InetSocketAddress address = (InetSocketAddress) proxy.address();
                factory.getProxySettings().setHost(address.getHostString()).setPort(address.getPort());
                return;
            }
        }
    }

    private static void shutdown(WebSocket ws) {
        // nv's disconnect() can interrupt the reader inside the Forge class loader
        // Close the socket directly and wake the writer with sendClose
        Socket raw = ws.getSocket();
        if (raw != null) {
            try {
                raw.close();
            } catch (IOException ignored) {
                // The network thread may have closed the same socket
            }
        }
        ws.sendClose(1000);
    }

    static byte[] deriveKey(String context, byte[] input) {
        int[] key = compress(IV, context.getBytes(StandardCharsets.UTF_8), 0x20);
        ByteBuffer output = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN);
        for (int word : compress(key, input, 0x40)) {
            output.putInt(word);
        }
        return output.array();
    }

    private static int[] compress(int[] key, byte[] input, int flags) {
        if (input.length > 64) {
            throw new IllegalArgumentException("Relay hash input exceeds one block");
        }
        int[] m = new int[16];
        ByteBuffer.wrap(Arrays.copyOf(input, 64)).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(m);
        int[] v = Arrays.copyOf(key, 16);
        System.arraycopy(IV, 0, v, 8, 4);
        v[14] = input.length;
        v[15] = flags | 1 | 2 | 8; // CHUNK_START, CHUNK_END, ROOT
        for (int round = 0; round < 7; round++) {
            for (int i = 0; i < 4; i++) {
                mix(v, i, 4 + i, 8 + i, 12 + i, m[2 * i], m[2 * i + 1]);
            }
            for (int i = 0; i < 4; i++) {
                mix(v, i, 4 + (i + 1) % 4, 8 + (i + 2) % 4, 12 + (i + 3) % 4,
                        m[8 + 2 * i], m[9 + 2 * i]);
            }
            int[] old = m.clone();
            for (int i = 0; i < 16; i++) {
                m[i] = old[PERMUTATION[i]];
            }
        }
        int[] result = new int[8];
        for (int i = 0; i < 8; i++) {
            result[i] = v[i] ^ v[8 + i];
        }
        return result;
    }

    private static void mix(int[] v, int a, int b, int c, int d, int x, int y) {
        v[a] += v[b] + x;
        v[d] = Integer.rotateRight(v[d] ^ v[a], 16);
        v[c] += v[d];
        v[b] = Integer.rotateRight(v[b] ^ v[c], 12);
        v[a] += v[b] + y;
        v[d] = Integer.rotateRight(v[d] ^ v[a], 8);
        v[c] += v[d];
        v[b] = Integer.rotateRight(v[b] ^ v[c], 7);
    }

    @Override
    public boolean isOpen() {
        return authenticated.isDone() && !closed.get();
    }

    // Packets are copied before return and dropped when the queue is full
    @Override
    public void send(byte[] destination, byte[] payload) throws IOException {
        if (!isOpen()) throw new IOException("Relay is closed");
        if (destination.length != 32 || payload.length > MAX_FRAME - DATAGRAM_HEADER) {
            throw new IOException("Invalid relay destination or packet size");
        }
        if (!outgoing.offerLast(ByteBuffer.allocate(DATAGRAM_HEADER + payload.length)
                .put((byte) 4).put(destination).put((byte) 0).put(payload).array())) {
            queueDrops.incrementAndGet();
        }
    }

    @Override
    public String statistics() {
        return " relayQueue=" + outgoing.size() + " relayDrops=" + queueDrops.get() + " rateLimits=" + rateLimits;
    }

    synchronized void open(String protocol, Consumer<byte[]> output) {
        if (write != null || closed.get()) return;
        if (!V3.equals(protocol) && !V2.equals(protocol)) {
            stop(new IOException("Unsupported relay protocol"));
            return;
        }
        bound = V3.equals(protocol);
        write = output;
        lastReceived = System.nanoTime();
        writer.start();
    }

    void frameSent() {
        sent.release();
    }

    // Only this thread writes binary frames, including authentication and keepalives
    private void writeLoop() {
        long nextPing = System.nanoTime() + PING_NANOS;
        try {
            while (!closed.get()) {
                long now = System.nanoTime();
                if (now - lastReceived > 3 * PING_NANOS) {
                    throw new IOException("Relay idle timeout");
                }
                byte[] frame;
                if (nextPing - now <= 0) {
                    frame = ByteBuffer.allocate(9).put((byte) 9).putLong(now).array();
                    nextPing = now + PING_NANOS;
                } else {
                    frame = outgoing.pollFirst(nextPing - now, TimeUnit.NANOSECONDS);
                    if (frame == null) continue;
                }
                // Keep one frame in nv's asynchronous queue so excess packets can still be dropped
                if (closed.get()) return;
                write.accept(frame);
                if (!sent.tryAcquire(8, TimeUnit.SECONDS)) {
                    throw new IOException("Relay write timed out");
                }
            }
        } catch (InterruptedException e) {
            try {
                stop(e);
            } finally {
                Thread.currentThread().interrupt();
            }
        } catch (IOException | RuntimeException e) {
            stop(e);
        }
    }

    void checkFragment(int length, boolean last) {
        if (length > MAX_FRAME - fragmentBytes) {
            stop(new IOException("Oversized relay frame"));
        } else {
            fragmentBytes = last ? 0 : fragmentBytes + length;
        }
    }

    void binary(byte[] message) {
        if (closed.get()) return;
        try {
            if (message == null || message.length > MAX_FRAME) {
                throw new IOException("Invalid relay message");
            }
            receive(ByteBuffer.wrap(message));
            lastReceived = System.nanoTime();
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            stop(e);
        }
    }

    private void receive(ByteBuffer data) throws IOException, GeneralSecurityException {
        if (!data.hasRemaining()) throw new IOException("Empty relay frame");
        // All v2 and v3 tags fit in a single QUIC varint byte
        int tag = Byte.toUnsignedInt(data.get());
        if (!authenticated.isDone()) {
            if (tag == 0 && identity != null && data.remaining() == 16) {
                outgoing.addFirst(answerChallenge(data));
                identity = null;
            } else if (tag == 2 && identity == null && !data.hasRemaining()) {
                authenticated.complete(null);
            } else {
                throw new IOException(tag == 3 ? "Relay rejected authentication" : "Invalid relay handshake");
            }
            return;
        }
        switch (tag) {
            case 6:
            case 7: {
                boolean batch = tag == 7;
                if (data.remaining() < (batch ? 35 : 33)) {
                    throw new IOException("Short relay datagram");
                }
                byte[] source = new byte[32];
                data.get(source).get(); // ECN
                int segment = batch ? Short.toUnsignedInt(data.getShort()) : 0;
                if (segment == 0) {
                    segment = data.remaining();
                }
                do {
                    byte[] packet = new byte[Math.min(segment, data.remaining())];
                    data.get(packet);
                    onPacket.accept(batch ? source.clone() : source, packet);
                } while (data.hasRemaining() && !closed.get());
                break;
            }
            case 8:
            case 10:
                break; // Peer liveness belongs to the session
            case 9: {
                if (data.remaining() != 8) {
                    throw new IOException("Invalid relay ping");
                }
                byte[] pong = ByteBuffer.allocate(9).put((byte) 10).put(data).array();
                if (!outgoing.offerFirst(pong)) {
                    outgoing.pollLast();
                    outgoing.offerFirst(pong);
                }
                break;
            }
            case 12:
                throw new IOException("Relay restarting");
            case 13: {
                if (!data.hasRemaining()) {
                    throw new IOException("Missing relay status");
                }
                int status = data.get();
                if (status == 1) {
                    throw new IOException("Relay identity already connected");
                }
                if (status == 2) {
                    rateLimits++;
                }
                break;
            }
            default:
                throw new IOException("Unexpected relay frame type " + tag);
        }
    }

    private byte[] answerChallenge(ByteBuffer challenge) throws GeneralSecurityException {
        String context = "iroh-relay handshake " + (bound ? "v3" : "v1") + " challenge signature";
        // v3 signs the canonical HTTPS base URL without the WebSocket /relay path
        byte[] url = (bound ? "https://" + host + "/" : "").getBytes(StandardCharsets.US_ASCII);
        byte[] input = ByteBuffer.allocate(16 + url.length).put(challenge).put(url).array();
        EdDSAEngine signer = new EdDSAEngine();
        signer.initSign(identity.getPrivate());
        byte[] signature = signer.signOneShot(deriveKey(context, input));
        // Postcard prefixes the signature length but keeps the key fixed size
        return ByteBuffer.allocate(98).put((byte) 1).put(publicId(identity)).put((byte) 64).put(signature).array();
    }

    @Override
    public void close() {
        stop(new IOException("Relay closed"));
    }

    private void stop(Throwable failure) {
        if (!closed.compareAndSet(false, true)) return;
        boolean interrupted = Thread.interrupted();
        try {
            authenticated.completeExceptionally(failure);
            outgoing.clear();
            outgoing.offerFirst(new byte[0]); // Wake pollFirst() or a pending write acknowledgement
            sent.release();
            if (socket != null) {
                shutdown(socket);
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private final class Listener extends WebSocketAdapter {
        @Override
        public void onThreadCreated(WebSocket ws, ThreadType type, Thread thread) {
            thread.setDaemon(true);
        }

        @Override
        public void onConnected(WebSocket ws, Map<String, List<String>> headers) {
            if (closed.get()) {
                shutdown(ws);
            } else {
                open(ws.getAgreedProtocol(), ws::sendBinary);
            }
        }

        @Override
        public void onFrame(WebSocket ws, WebSocketFrame frame) {
            if (frame.isTextFrame()) {
                stop(new IOException("Unexpected text from relay"));
            }
            if (frame.isBinaryFrame() || frame.isContinuationFrame()) {
                checkFragment(frame.getPayloadLength(), frame.getFin());
            }
        }

        @Override
        public void onBinaryMessage(WebSocket ws, byte[] message) {
            // Either nv thread may call onConnected after the other starts reading
            open(ws.getAgreedProtocol(), ws::sendBinary);
            binary(message);
        }

        @Override
        public void onFrameSent(WebSocket ws, WebSocketFrame frame) {
            if (frame.isBinaryFrame()) {
                frameSent();
            }
        }

        @Override
        public void onDisconnected(WebSocket ws, WebSocketFrame server,
                                   WebSocketFrame client, boolean byServer) {
            stop(new IOException("Relay disconnected"));
        }

        @Override
        public void onError(WebSocket ws, WebSocketException failure) {
            stop(failure);
        }

        @Override
        public void handleCallbackError(WebSocket ws, Throwable failure) {
            stop(failure);
        }
    }
}
