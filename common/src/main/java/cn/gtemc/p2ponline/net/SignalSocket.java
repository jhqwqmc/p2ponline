package cn.gtemc.p2ponline.net;

import com.neovisionaries.ws.client.*;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

abstract class SignalSocket implements Signal {
    static final AddressPolicy PUBLIC = ip -> Invite.usable(ip) && NetworkInterface.getByInetAddress(ip) == null;
    private static final int CONNECT_MS = 5000;
    private static final int IDLE_MS = 35000;
    private static final int MAX_MESSAGE = 65536;
    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);
    private final ArrayBlockingQueue<WebSocketFrame> outgoing = new ArrayBlockingQueue<>(32);
    private final CompletableFuture<Void> connected = new CompletableFuture<>();
    private final CompletableFuture<Void> handshake = new CompletableFuture<>();
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile Transport transport;

    protected final void open(String url, AddressPolicy addresses) throws IOException {
        if (url == null || url.length() > 2048) {
            throw new IOException("Invalid WebSocket URL");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid WebSocket URL", e);
        }
        if (!("wss".equals(uri.getScheme()) || "ws".equals(uri.getScheme()))
                || uri.getHost() == null || uri.getHost().length() > 253 || uri.getHost().contains("%")
                || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || uri.getPort() == 0 || uri.getPort() > 65535 || uri.getRawAuthority().endsWith(":")) {
            throw new IOException("Invalid WebSocket endpoint");
        }
        if (closed.get() || !started.compareAndSet(false, true)) {
            throw new IOException("Socket already used");
        }
        transport = new Transport(uri, addresses, MAX_MESSAGE, null);
        Routes.worker("signal-writer", this::run);
        await(connected, "WebSocket connection");
    }

    protected final void ready() {
        handshake.complete(null);
    }

    protected final void awaitReady() throws IOException {
        await(handshake, "Signaling handshake");
    }

    private void await(CompletableFuture<Void> future, String stage) throws IOException {
        try {
            future.get(CONNECT_MS, TimeUnit.MILLISECONDS);
            if (!active()) throw new IOException(stage + " closed");
        } catch (InterruptedException e) {
            try {
                stop(e);
                throw new IOException(stage + " interrupted", e);
            } finally {
                Thread.currentThread().interrupt();
            }
        } catch (TimeoutException | ExecutionException e) {
            stop(e);
            throw new IOException(stage + " failed", e.getCause() == null ? e : e.getCause());
        }
    }

    private boolean active() {
        return !closed.get() && transport != null && transport.isOpen();
    }

    @Override
    public boolean isOpen() {
        return handshake.isDone() && active();
    }

    // Some protocols subscribe before ready()
    protected final void write(String text) throws IOException {
        if (!active()) throw new IOException("Signaling socket closed");
        if (text == null || text.length() > MAX_MESSAGE) {
            throw new IOException("Invalid signaling message size");
        }
        WebSocketFrame frame = WebSocketFrame.createTextFrame(text);
        if (frame.getPayloadLength() > MAX_MESSAGE) {
            throw new IOException("Oversized signaling message");
        }
        if (!outgoing.offer(frame)) {
            throw new IOException("Signaling send queue full");
        }
    }

    protected abstract void message(String text) throws IOException;

    // Runs on the writer about once per second after the handshake
    protected void tick() throws IOException {
    }

    private void run() {
        try {
            if (closed.get()) return;
            transport.connectWebSocket(bytes ->
                    message(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()), this::stop);
            connected.complete(null);
            long nextTick = System.nanoTime() + SECOND;
            long nextPing = System.nanoTime() + 15 * SECOND;
            while (!closed.get()) {
                long now = System.nanoTime();
                if (nextTick - now <= 0) {
                    if (now - transport.lastFrame > TimeUnit.MILLISECONDS.toNanos(IDLE_MS)) {
                        throw new IOException("WebSocket heartbeat timed out");
                    }
                    if (handshake.isDone()) {
                        tick();
                    }
                    nextTick = now + SECOND;
                }
                if (nextPing - now <= 0) {
                    transport.send(WebSocketFrame.createPingFrame());
                    nextPing = now + 15 * SECOND;
                }
                WebSocketFrame frame = outgoing.poll(nextTick - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (frame != null && !closed.get()) {
                    transport.send(frame);
                }
            }
        } catch (InterruptedException e) {
            try {
                stop(e);
            } finally {
                Thread.currentThread().interrupt();
            }
        } catch (IOException | WebSocketException | RuntimeException e) {
            stop(e);
        }
    }

    @Override
    public void close() {
        stop(new IOException("Signaling socket closed"));
    }

    private void stop(Throwable cause) {
        if (!closed.compareAndSet(false, true)) return;
        boolean interrupted = Thread.interrupted();
        try {
            connected.completeExceptionally(cause);
            handshake.completeExceptionally(cause);
            outgoing.clear();
            if (transport != null) {
                transport.close();
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    interface AddressPolicy {
        boolean allows(InetAddress ip) throws IOException;

        default void checkHost(String host) throws IOException {
            if (host == null || host.isEmpty() || host.length() > 253 || host.contains("%")) {
                throw new IOException("Invalid signaling host");
            }
            for (InetAddress ip : InetAddress.getAllByName(host)) {
                if (!allows(ip)) {
                    throw new IOException("Disallowed signaling address");
                }
            }
        }
    }

    interface Message {
        void accept(byte[] bytes) throws IOException;
    }

    // nv 2.14 races resolved IPs, so validate the actual address on each connection, including MQTT
    // JSSE verifies the original host on both TLS transports
    static final class Transport extends SSLSocketFactory implements AutoCloseable {
        private final URI uri;
        private final AddressPolicy addresses;
        private final boolean secure;
        private final int maxMessage;
        private final String protocol;
        private final Set<Socket> connections = ConcurrentHashMap.newKeySet();
        private final Semaphore sent = new Semaphore(0);
        private volatile WebSocket ws;
        private volatile boolean closed;
        private volatile long lastFrame;

        Transport(URI uri, AddressPolicy addresses, int maxMessage, String protocol) {
            this.uri = uri;
            this.addresses = addresses;
            this.secure = "wss".equals(uri.getScheme()) || "mqtts".equals(uri.getScheme());
            this.maxMessage = maxMessage;
            this.protocol = protocol;
        }

        boolean isOpen() {
            return !closed && (maxMessage == 0 ? !connections.isEmpty() : ws != null && ws.isOpen());
        }

        void connectWebSocket(Message receive, Consumer<Throwable> failure)
                throws IOException, WebSocketException {
            WebSocketFactory factory = new WebSocketFactory().setSocketFactory(this).setSSLSocketFactory(this)
                    .setVerifyHostname(true).setConnectionTimeout(CONNECT_MS).setSocketTimeout(IDLE_MS);
            ws = factory.createSocket(uri).setDirectTextMessage(true).addListener(new WebSocketAdapter() {
                private final AtomicInteger pendingPongs = new AtomicInteger();

                @Override
                public void onThreadCreated(WebSocket socket, ThreadType type, Thread thread) {
                    thread.setDaemon(true);
                }

                @Override
                public void onFrame(WebSocket socket, WebSocketFrame frame) throws IOException {
                    lastFrame = System.nanoTime();
                    // nv queues a pong for each ping outside the data queue
                    if (frame.isPingFrame() && pendingPongs.incrementAndGet() > 32) {
                        throw new IOException("Too many outstanding WebSocket pings");
                    }
                }

                @Override
                public void onTextMessage(WebSocket socket, byte[] bytes) throws IOException {
                    if (protocol != null) {
                        throw new IOException("Expected binary MQTT message");
                    }
                    if (!closed) {
                        receive.accept(bytes == null ? new byte[0] : bytes);
                    }
                }

                @Override
                public void onBinaryMessage(WebSocket socket, byte[] bytes) throws IOException {
                    if (protocol == null) {
                        throw new IOException("Expected text signaling message");
                    }
                    if (!protocol.equals(socket.getAgreedProtocol())) {
                        throw new IOException("Missing MQTT protocol");
                    }
                    if (!closed && bytes != null) {
                        receive.accept(bytes);
                    }
                }

                @Override
                public void onFrameSent(WebSocket socket, WebSocketFrame frame) {
                    if (frame.isPongFrame()) {
                        pendingPongs.decrementAndGet();
                    }
                    if (frame.isTextFrame() || frame.isBinaryFrame() || frame.isPingFrame()) {
                        sent.release();
                    }
                }

                @Override
                public void onDisconnected(WebSocket socket, WebSocketFrame server,
                                           WebSocketFrame client, boolean byServer) {
                    failure.accept(new IOException("WebSocket disconnected"));
                }

                @Override
                public void onError(WebSocket socket, WebSocketException e) {
                    failure.accept(e);
                }

                @Override
                public void handleCallbackError(WebSocket socket, Throwable e) {
                    failure.accept(e);
                }
            });
            if (protocol != null) {
                ws.addProtocol(protocol);
            }
            if (closed) throw new IOException("Signaling transport closed");
            ws.connect();
            lastFrame = System.nanoTime();
            if (!isOpen() || protocol != null && !protocol.equals(ws.getAgreedProtocol())) {
                close();
                throw new IOException("WebSocket protocol unavailable");
            }
        }

        // Keep only one application frame in nv's asynchronous queue and wait only on the writer
        void send(WebSocketFrame frame) throws IOException, InterruptedException {
            if (!isOpen()) throw new IOException("WebSocket closed");
            ws.sendFrame(frame);
            if (!sent.tryAcquire(5, TimeUnit.SECONDS)) {
                throw new IOException("WebSocket write timed out");
            }
        }

        @Override
        public void close() {
            closed = true;
            sent.release();
            // Closing the sockets also cancels TLS and HTTP upgrade
            for (Socket raw : connections) {
                try {
                    raw.close();
                } catch (IOException ignored) {
                    // Already closed by the peer
                }
            }
            // nv's disconnect() can interrupt class loading and close Forge's shared ZIP channel
            // A close frame wakes an idle writer without interrupting it
            if (ws != null) {
                ws.sendClose(1000);
            }
        }

        private SSLSocketFactory defaults() {
            return (SSLSocketFactory) SSLSocketFactory.getDefault();
        }

        @Override
        public Socket createSocket() {
            return new CheckedSocket();
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return defaults().getSupportedCipherSuites();
        }

        @Override
        public String[] getDefaultCipherSuites() {
            return defaults().getDefaultCipherSuites();
        }

        @Override
        public Socket createSocket(Socket s, String h, int p, boolean c) {
            throw unsupported();
        }

        @Override
        public Socket createSocket(String h, int p) {
            throw unsupported();
        }

        @Override
        public Socket createSocket(InetAddress a, int p) {
            throw unsupported();
        }

        @Override
        public Socket createSocket(String h, int p, InetAddress l, int q) {
            throw unsupported();
        }

        @Override
        public Socket createSocket(InetAddress a, int p, InetAddress l, int q) {
            throw unsupported();
        }

        private UnsupportedOperationException unsupported() {
            return new UnsupportedOperationException("Expected an unconnected socket");
        }

        private final class CheckedSocket extends Socket {
            private final Socket raw = new Socket(Proxy.NO_PROXY);
            private Socket stream = raw;

            @Override
            public void connect(SocketAddress address, int timeout) throws IOException {
                if (!(address instanceof InetSocketAddress)) {
                    throw new IOException("Invalid signaling address");
                }
                InetSocketAddress target = (InetSocketAddress) address;
                InetAddress ip = target.getAddress();
                if (ip == null || !addresses.allows(ip)) {
                    throw new IOException(protocol == null ? "Disallowed signaling address" : "Disallowed MQTT broker address");
                }
                connections.add(raw);
                if (closed) throw new IOException("Signaling transport closed");
                raw.connect(target, timeout);
                raw.setSoTimeout(CONNECT_MS);
                raw.setTcpNoDelay(true);
                if (secure) {
                    SSLSocket tls = (SSLSocket) defaults().createSocket(raw, uri.getHost(), target.getPort(), true);
                    SSLParameters parameters = tls.getSSLParameters();
                    parameters.setEndpointIdentificationAlgorithm("HTTPS");
                    tls.setSSLParameters(parameters);
                    tls.startHandshake();
                    stream = tls;
                }
                stream.setSoTimeout(IDLE_MS);
            }

            @Override
            public InputStream getInputStream() throws IOException {
                InputStream input = stream.getInputStream();
                return maxMessage == 0 ? input : new FrameInput(input, maxMessage);
            }

            @Override
            public OutputStream getOutputStream() throws IOException {
                return stream.getOutputStream();
            }

            @Override
            public void setSoTimeout(int ms) throws SocketException {
                stream.setSoTimeout(ms);
            }

            @Override
            public void close() throws IOException {
                connections.remove(raw);
                raw.close();
            }
        }
    }

    // nv allocates bodies and frames before calling listeners
    // Check each record length first and leave protocol validation to nv
    private static final class FrameInput extends InputStream {
        private static final int MAX_HEADERS = 16384;
        private final BufferedInputStream input;
        private final int limit;
        private int remaining;
        private int fragments;
        private int bytes;
        private boolean upgraded;

        FrameInput(InputStream input, int limit) {
            this.input = new BufferedInputStream(input);
            this.limit = limit;
        }

        private int next() throws IOException {
            int b = input.read();
            if (b < 0) throw new EOFException();
            return b;
        }

        private int upgrade() throws IOException {
            String prefix = "HTTP/1.1 101";
            int line = 0;
            for (int i = 0; i < MAX_HEADERS; i++) {
                int b = next();
                if (i < prefix.length() && b != prefix.charAt(i)
                        || i == prefix.length() && b != ' ' && b != '\r') {
                    throw new IOException("WebSocket upgrade rejected");
                }
                if (b == '\r') {
                    if (++i >= MAX_HEADERS || next() != '\n') {
                        throw new IOException("Invalid upgrade header");
                    }
                    if (line == 0) return i + 1;
                    line = 0;
                } else {
                    if (b == '\n') throw new IOException("Invalid upgrade header");
                    line++;
                }
            }
            throw new IOException("Oversized upgrade headers");
        }

        private int frame() throws IOException {
            int first = input.read();
            if (first == -1) return -1;
            int length = next();
            if (length >= 128) throw new IOException("Masked server frame");
            int extended = length == 127 ? 8 : length == 126 ? 2 : 0;
            if (extended > 0) {
                length = 0;
                for (int i = 0; i < extended; i++) {
                    length = length * 256 + next();
                    if (length > limit) {
                        throw new IOException("Oversized WebSocket frame");
                    }
                }
            }
            if ((first & 8) == 0) {
                if (++fragments > 64 || length > limit - bytes) {
                    throw new IOException("Oversized WebSocket message");
                }
                bytes += length;
                if ((first & 128) != 0) {
                    fragments = bytes = 0;
                }
            }
            return 2 + extended + length;
        }

        private boolean availableRecord() throws IOException {
            if (remaining == 0) {
                input.mark(MAX_HEADERS);
                remaining = upgraded ? frame() : upgrade();
                upgraded = true;
                input.reset();
            }
            return remaining > 0;
        }

        @Override
        public int read() throws IOException {
            if (!availableRecord()) return -1;
            remaining--;
            return input.read();
        }

        @Override
        public int read(byte[] data, int offset, int length) throws IOException {
            if (length == 0) return 0;
            if (!availableRecord()) return -1;
            int n = input.read(data, offset, Math.min(remaining, length));
            if (n > 0) {
                remaining -= n;
            }
            return n;
        }

        @Override
        public void close() throws IOException {
            input.close();
        }
    }
}
