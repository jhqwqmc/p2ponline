package cn.gtemc.p2ponline.net;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

final class RelayPiping implements Relay {
    static final String HOST = "ppng.io";
    private static final String BASE = "https://" + HOST;
    private static final int MAX_PEERS = 16;
    private static final int MAX_HANDSHAKE = 320;
    private static final int IDLE_MS = 15000;
    private static final long IDLE = TimeUnit.MILLISECONDS.toNanos(IDLE_MS);
    private final String base;
    private final byte[] local;
    private final BiConsumer<byte[], byte[]> receive;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicLong dropped = new AtomicLong();
    private final Set<HttpURLConnection> requests = ConcurrentHashMap.newKeySet();
    private final Set<String> pending = ConcurrentHashMap.newKeySet();
    // RoomCode and Wire authenticate the encrypted handshakes sent to the shared inbox
    private final ArrayBlockingQueue<Envelope> handshakes = new ArrayBlockingQueue<>(32);
    private final Map<String, Link> links = new HashMap<>();
    private Thread inbox;
    private Thread sender;

    RelayPiping(String base, KeyPair identity, BiConsumer<byte[], byte[]> receive) {
        this.base = base;
        this.local = IrohRelay.publicId(identity);
        this.receive = receive;
        inbox = Routes.worker("piping-inbox", this::listen);
    }

    static RelayPiping connect(KeyPair identity, BiConsumer<byte[], byte[]> receive) throws IOException {
        if (!probe()) throw new IOException("Piping transfer unavailable");
        return new RelayPiping(BASE, identity, receive);
    }

    // Read the nonce before the PUT finishes to detect proxies that buffer the stream
    static boolean probe() throws IOException {
        FutureTask<Boolean> task = new FutureTask<>(() -> {
            for (InetAddress address : InetAddress.getAllByName(HOST)) {
                if (!Invite.usable(address)) {
                    throw new IOException("Non-public Piping server address");
                }
            }
            return transfer(BASE);
        });
        Routes.worker("piping-probe", task);
        try {
            return task.get(9, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted testing Piping");
        } catch (TimeoutException | ExecutionException failure) {
            throw new IOException("Failed testing Piping", failure);
        } finally {
            task.cancel(true);
        }
    }

    static boolean transfer(String base) throws IOException {
        String path = channel(Invite.random(32), Invite.random(32));
        HttpURLConnection put = request(base, path, 4000);
        HttpURLConnection get = request(base, path, 4000);
        byte[] nonce = Invite.random(32);
        try (DataOutputStream output = upload(put)) {
            write(output, nonce);
            try (DataInputStream input = download(get)) {
                return Arrays.equals(nonce, read(input, nonce.length));
            }
        } finally {
            get.disconnect();
            put.disconnect();
        }
    }

    private static String channel(byte[] to, byte[] from) {
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            hash.update(to);
            if (from != null) {
                hash.update(from);
            }
            return "/p2ponline/v1/" + Invite.base64(hash.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static HttpURLConnection request(String base, String path, int timeout) throws IOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException();
        }
        HttpURLConnection connection = (HttpURLConnection) new URL(base + path).openConnection();
        connection.setConnectTimeout(4000);
        connection.setReadTimeout(timeout);
        connection.setUseCaches(false);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Cache-Control", "no-store");
        connection.setRequestProperty("Accept-Encoding", "identity");
        return connection;
    }

    private static DataInputStream download(HttpURLConnection get) throws IOException {
        if (get.getResponseCode() != HttpURLConnection.HTTP_OK) {
            throw new IOException("Piping request rejected");
        }
        return new DataInputStream(get.getInputStream());
    }

    private static DataOutputStream upload(HttpURLConnection put) throws IOException {
        put.setRequestMethod("PUT");
        put.setRequestProperty("Content-Type", "application/octet-stream");
        put.setDoOutput(true);
        put.setChunkedStreamingMode(4096);
        return new DataOutputStream(put.getOutputStream());
    }

    private static void write(DataOutputStream stream, byte[] packet) throws IOException {
        stream.writeShort(packet.length);
        stream.write(packet);
        stream.flush();
    }

    private static byte[] read(DataInputStream stream, int limit) throws IOException {
        int length = stream.readUnsignedShort();
        if (length == 0 || length > limit) {
            throw new IOException("Invalid Piping packet length");
        }
        byte[] packet = new byte[length];
        stream.readFully(packet);
        return packet;
    }

    private static boolean handshake(byte[] packet) {
        if (packet.length < 29 || packet.length > MAX_HANDSHAKE) return false;
        byte kind = packet[0];
        return kind == RoomCode.QUERY || kind == RoomCode.ANSWER || kind == Wire.HELLO || kind == Wire.WELCOME;
    }

    private HttpURLConnection open(String path, int timeout) throws IOException {
        HttpURLConnection connection = request(base, path, timeout);
        requests.add(connection);
        if (closed.get()) {
            release(connection);
            throw new IOException("Piping relay closed");
        }
        return connection;
    }

    private void release(HttpURLConnection connection) {
        requests.remove(connection);
        connection.disconnect();
    }

    private void listen() {
        String path = channel(local, null);
        int failures = 0;
        while (isOpen()) {
            try {
                HttpURLConnection get = open(path, 60000);
                try (DataInputStream input = download(get)) {
                    byte[] source = new byte[32];
                    input.readFully(source);
                    byte[] packet = read(input, MAX_HANDSHAKE);
                    if (handshake(packet) && !Arrays.equals(source, local) && isOpen()) {
                        receive.accept(source, packet);
                    }
                    failures = 0;
                } finally {
                    release(get);
                }
            } catch (SocketTimeoutException idle) {
                // An unmatched long poll expires normally
            } catch (IOException | RuntimeException unavailable) {
                if (++failures >= 3) {
                    close();
                } else {
                    pause();
                }
            }
        }
    }

    private void sendHandshakes() {
        while (isOpen()) {
            Envelope envelope = null;
            try {
                envelope = handshakes.take();
                HttpURLConnection put = open(envelope.path, 5000);
                try {
                    try (DataOutputStream output = upload(put)) {
                        output.write(local);
                        write(output, envelope.payload);
                    }
                    // Bound the progress response and release the path before the next handshake
                    try (InputStream response = download(put)) {
                        byte[] buffer = new byte[512];
                        int n;
                        int total = 0;
                        while (isOpen() && (n = response.read(buffer)) >= 0) {
                            if ((total += n) > 2048) {
                                throw new IOException("Oversized Piping response");
                            }
                        }
                    }
                } finally {
                    release(put);
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                return;
            } catch (IOException | RuntimeException unavailable) {
                dropped.incrementAndGet(); // The room retries unanswered handshakes
            } finally {
                if (envelope != null) {
                    pending.remove(envelope.path);
                }
            }
        }
    }

    @Override
    public synchronized void send(byte[] destination, byte[] packet) throws IOException {
        if (!isOpen() || destination.length != 32 || packet.length == 0 || packet.length > Routes.MTU) {
            throw new IOException("Invalid Piping datagram");
        }
        if (handshake(packet)) {
            if (sender == null) {
                sender = Routes.worker("piping-handshakes", this::sendHandshakes);
            }
            // Room retries outpace unmatched PUTs, so allow only one pending request per recipient
            Envelope envelope = new Envelope(destination, packet);
            if (pending.add(envelope.path) && !handshakes.offer(envelope)) {
                pending.remove(envelope.path);
                dropped.incrementAndGet();
            }
            return;
        }
        if (packet[0] != Wire.FRAME || packet.length < 34) {
            throw new IOException("Invalid Piping frame");
        }
        String id = Invite.base64(destination);
        Link link = links.get(id);
        if (link == null) {
            links.values().removeIf(entry -> !entry.active());
            if (links.size() >= MAX_PEERS) {
                throw new IOException("Too many Piping peers");
            }
            links.put(id, link = new Link(destination.clone()));
        }
        link.send(packet);
    }

    // A standby probe would open two streams per iroh peer
    @Override
    public synchronized boolean canProbe(byte[] destination) {
        Link link = links.get(Invite.base64(destination));
        return link != null && System.nanoTime() - link.lastReceived < IDLE;
    }

    private void pause() {
        if (!isOpen()) return;
        try {
            Thread.sleep(1000);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isOpen() {
        return !closed.get();
    }

    @Override
    public synchronized String statistics() {
        int queued = handshakes.size();
        for (Link link : links.values()) {
            queued += link.queue.size();
        }
        return " relayQueue=" + queued + " relayDrops=" + dropped.get();
    }

    @Override
    public synchronized void close() {
        if (!closed.compareAndSet(false, true)) return;
        if (inbox != null) {
            inbox.interrupt();
        }
        if (sender != null) {
            sender.interrupt();
        }
        handshakes.clear();
        pending.clear();
        for (Link link : links.values()) {
            link.stop();
        }
        links.clear();
        // Older JDKs may block on JSSE disconnect, so keep it off the room thread
        if (!requests.isEmpty()) {
            Routes.worker("piping-close", () -> requests.forEach(HttpURLConnection::disconnect));
        }
    }

    private static final class Envelope {
        final String path;
        final byte[] payload;

        Envelope(byte[] to, byte[] payload) {
            this.path = channel(to, null);
            this.payload = payload.clone();
        }
    }

    // https://github.com/nwtgck/piping-server pairs one PUT with one GET, so each peer needs two paths
    private final class Link {
        final byte[] remote;
        final String incoming;
        final String outgoing;
        final ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(256);
        volatile long lastSend;
        volatile long lastReceived = System.nanoTime();
        Thread reader;
        Thread writer;

        Link(byte[] remote) {
            this.remote = remote;
            incoming = channel(local, remote);
            outgoing = channel(remote, local);
        }

        boolean active() {
            return isOpen() && System.nanoTime() - lastSend < IDLE;
        }

        void send(byte[] packet) {
            lastSend = System.nanoTime();
            if (!queue.offer(packet.clone())) {
                dropped.incrementAndGet();
            }
            if (reader == null || !reader.isAlive()) {
                reader = Routes.worker("piping-read", this::readLoop);
            }
            if (writer == null || !writer.isAlive()) {
                writer = Routes.worker("piping-write", this::writeLoop);
            }
        }

        private void readLoop() {
            while (active()) {
                try {
                    HttpURLConnection get = open(incoming, IDLE_MS);
                    try (DataInputStream input = download(get)) {
                        while (active()) {
                            byte[] frame = read(input, Routes.MTU);
                            if (frame.length < 34 || frame[0] != Wire.FRAME) {
                                throw new IOException("Bad game frame");
                            }
                            lastReceived = System.nanoTime();
                            if (isOpen()) {
                                receive.accept(remote, frame);
                            }
                        }
                    } finally {
                        release(get);
                    }
                } catch (IOException | RuntimeException offline) {
                    if (active()) {
                        pause();
                    }
                }
            }
        }

        private void writeLoop() {
            while (active()) {
                try {
                    HttpURLConnection put = open(outgoing, IDLE_MS);
                    try (DataOutputStream output = upload(put)) {
                        while (active()) {
                            byte[] data = queue.poll(IDLE_MS, TimeUnit.MILLISECONDS);
                            if (data == null) return;
                            write(output, data);
                        }
                    } finally {
                        release(put);
                    }
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (IOException | RuntimeException offline) {
                    if (active()) {
                        pause();
                    }
                }
            }
        }

        void stop() {
            reader.interrupt();
            writer.interrupt();
            queue.clear();
        }
    }
}
