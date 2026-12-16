package cn.gtemc.p2ponline.net;

import com.neovisionaries.ws.client.WebSocketException;
import com.neovisionaries.ws.client.WebSocketFrame;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

final class MqttSignal implements Signal {
    private static final Pattern PATH = Pattern.compile("(?:/[A-Za-z0-9._~-]+)*/?");
    private static final int MAX_PAYLOAD = 1024;
    private static final int KEEP_ALIVE = 30;
    private static final int CONNECT_MS = 8000;
    private static final long PING_NANOS = TimeUnit.SECONDS.toNanos(KEEP_ALIVE / 2);
    private static final int MAX_WS_MESSAGE = 8192;
    private static final int CONNACK = 0x20;
    private static final int SUBACK = 0x90;
    private static final int PUBLISH = 0x30;
    private static final int PINGRESP = 0xd0;
    private final String topic;
    private final byte[] topicBytes;
    private final BiConsumer<String, byte[]> receiver;
    private final CompletableFuture<Void> subscribed = new CompletableFuture<>();
    private final ArrayBlockingQueue<byte[]> outgoing = new ArrayBlockingQueue<>(32);
    private final AtomicBoolean closed = new AtomicBoolean();
    // Only the reader changes the decoder and handshake phase
    private final byte[] packet;
    private SignalSocket.Transport transport;
    private volatile boolean pingPending;
    private int count;
    private int headerSize;
    private int bodySize;
    private int expected = CONNACK;

    MqttSignal(String topic, BiConsumer<String, byte[]> receiver) throws IOException {
        this.topic = topic;
        this.topicBytes = topicBytes(topic);
        this.receiver = Objects.requireNonNull(receiver);
        this.packet = new byte[3 + 2 + topicBytes.length + MAX_PAYLOAD];
    }

    static MqttSignal connect(String url, String subscribeTopic, BiConsumer<String, byte[]> receiver,
                              SignalSocket.AddressPolicy addresses) throws IOException {
        URI endpoint = endpoint(url);
        MqttSignal client = new MqttSignal(subscribeTopic, receiver);
        boolean webSocket = endpoint.getScheme().startsWith("ws");
        client.transport = new SignalSocket.Transport(endpoint, addresses, webSocket ? MAX_WS_MESSAGE : 0, "mqtt");
        boolean connected = false;
        boolean interrupted = false;
        try {
            Routes.worker("mqtt-reader", () -> client.open(endpoint, webSocket));
            client.subscribed.get(CONNECT_MS, TimeUnit.MILLISECONDS);
            if (!client.isOpen()) {
                throw new IOException("MQTT disconnected during subscription");
            }
            connected = true;
            return client;
        } catch (InterruptedException e) {
            interrupted = true;
            throw new IOException("MQTT connection interrupted", e);
        } catch (TimeoutException e) {
            throw new IOException("MQTT subscription timed out", e);
        } catch (ExecutionException e) {
            throw new IOException("MQTT connection failed", e.getCause());
        } finally {
            try {
                if (!connected) {
                    client.close();
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    static URI endpoint(String url) throws IOException {
        if (url == null || url.length() > 512) {
            throw new IOException("Invalid MQTT URL");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid MQTT URL", e);
        }
        String scheme = uri.getScheme();
        String path = uri.getRawPath();
        boolean tcp = "mqtt".equals(scheme) || "mqtts".equals(scheme);
        boolean ws = "ws".equals(scheme) || "wss".equals(scheme);
        if (uri.getHost() == null || uri.getHost().length() > 253 || uri.getHost().contains("%")
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getPort() == 0 || uri.getPort() > 65535 || uri.getRawAuthority().endsWith(":")
                || !(tcp && (path.isEmpty() || "/".equals(path)) || ws && !path.isEmpty()
                && PATH.matcher(path).matches() && !path.contains("/../") && !path.endsWith("/..")
                && !path.contains("/./") && !path.endsWith("/."))) {
            throw new IOException("Invalid anonymous MQTT endpoint");
        }
        return uri;
    }

    private static byte[] topicBytes(String topic) throws IOException {
        if (!Signal.validTopic(topic)) {
            throw new IOException("Invalid signaling topic");
        }
        return topic.getBytes(StandardCharsets.US_ASCII);
    }

    private static ByteBuffer header(int command, int body) {
        ByteBuffer data = ByteBuffer.allocate(body + (body < 128 ? 2 : 3)).put((byte) command);
        if (body >= 128) {
            data.put((byte) (body | 0x80));
        }
        return data.put((byte) (body < 128 ? body : body >>> 7));
    }

    private void open(URI uri, boolean webSocket) {
        try {
            if (webSocket) {
                transport.connectWebSocket(bytes -> receive(bytes, bytes.length), this::stop);
                start(data -> transport.send(WebSocketFrame.createBinaryFrame(data)));
            } else {
                readTcp(uri);
            }
        } catch (IOException | WebSocketException | RuntimeException e) {
            stop(e);
        }
    }

    private void readTcp(URI uri) throws IOException {
        int port = uri.getPort() >= 0 ? uri.getPort() : ("mqtts".equals(uri.getScheme()) ? 8883 : 1883);
        try (Socket socket = transport.createSocket()) {
            socket.connect(new InetSocketAddress(uri.getHost(), port), CONNECT_MS);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            start(data -> {
                out.write(data);
                out.flush();
            });
            byte[] buffer = new byte[2048];
            while (!closed.get()) {
                int n = in.read(buffer);
                if (n < 0) throw new IOException("MQTT disconnected");
                receive(buffer, n);
            }
        }
    }

    void start(Output out) {
        if (!closed.get()) {
            Routes.worker("mqtt-writer", () -> writeLoop(out));
        }
    }

    private void writeLoop(Output out) {
        try {
            if (closed.get()) return;
            // MQTT 3.1.1 clean session with a temporary 23-character alphanumeric ID
            byte[] id = UUID.randomUUID().toString().replace("-", "").substring(0, 23)
                    .getBytes(StandardCharsets.US_ASCII);
            out.write(header(0x10, 12 + id.length).putShort((short) 4).putInt(0x4d515454)
                    .put((byte) 4).put((byte) 2).putShort((short) KEEP_ALIVE)
                    .putShort((short) id.length).put(id).array());
            long nextPing = System.nanoTime() + PING_NANOS;
            while (!closed.get()) {
                long wait = nextPing - System.nanoTime();
                if (wait <= 0) {
                    if (pingPending) {
                        throw new IOException("MQTT heartbeat timed out");
                    }
                    pingPending = true;
                    out.write(new byte[]{(byte) 0xc0, 0});
                    nextPing = System.nanoTime() + PING_NANOS;
                } else {
                    byte[] data = outgoing.poll(wait, TimeUnit.NANOSECONDS);
                    if (data != null && !closed.get()) {
                        out.write(data);
                    }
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

    @Override
    public boolean isOpen() {
        return subscribed.isDone() && !closed.get() && (transport == null || transport.isOpen());
    }

    @Override
    public void send(String topic, byte[] bytes) throws IOException {
        if (!isOpen()) throw new IOException("MQTT is closed");
        byte[] name = topicBytes(topic);
        if (bytes == null || bytes.length > MAX_PAYLOAD) {
            throw new IOException("Invalid MQTT message size");
        }
        byte[] data = header(PUBLISH, 2 + name.length + bytes.length)
                .putShort((short) name.length).put(name).put(bytes).array();
        if (!outgoing.offer(data)) throw new IOException("MQTT send queue full");
    }

    // MQTT packets can span or share WebSocket messages
    // The maximum Remaining Length fits in two bytes
    void receive(byte[] bytes, int length) throws IOException {
        for (int i = 0; i < length && !closed.get(); i++) {
            packet[count++] = bytes[i];
            if (count == 1) continue;
            if (count == 2) {
                headerSize = packet[1] < 0 ? 3 : 2;
                bodySize = packet[1] & 127;
                if (headerSize == 3) continue;
            } else if (count == 3 && headerSize == 3) {
                if (packet[2] <= 0) throw new IOException("Invalid MQTT length");
                bodySize |= packet[2] << 7;
                if (bodySize > packet.length - 3) {
                    throw new IOException("Oversized MQTT packet");
                }
            }
            if (count == headerSize + bodySize) {
                handle(packet[0] & 255, headerSize, bodySize);
                count = 0;
            }
        }
    }

    private void handle(int command, int offset, int size) throws IOException {
        if (expected == CONNACK) {
            if (command != CONNACK || size != 2 || packet[offset] != 0 || packet[offset + 1] != 0) {
                throw new IOException("MQTT connection rejected");
            }
            expected = SUBACK;
            // Packet ID 1, one exact topic and QoS 0
            outgoing.add(header(0x82, 5 + topicBytes.length).putShort((short) 1)
                    .putShort((short) topicBytes.length).put(topicBytes).put((byte) 0).array());
        } else if (command == SUBACK && expected == SUBACK) {
            if (size != 3 || packet[offset] != 0 || packet[offset + 1] != 1 || packet[offset + 2] != 0) {
                throw new IOException("MQTT subscription rejected");
            }
            expected = 0;
            subscribed.complete(null);
        } else if (command == PINGRESP && size == 0 && pingPending) {
            pingPending = false;
        } else if (command == PUBLISH || command == (PUBLISH | 1)) {
            if (size < 2 || packet[offset] != 0 || packet[offset + 1] != topicBytes.length) {
                throw new IOException("Invalid MQTT topic length");
            }
            int start = offset + 2 + topicBytes.length;
            if (start > count) throw new IOException("Truncated MQTT topic");
            // Discard retained messages and unrelated topics even before SUBACK
            if (command != PUBLISH || expected != 0) return;
            for (int i = 0; i < topicBytes.length; i++) {
                if (packet[offset + 2 + i] != topicBytes[i]) return;
            }
            receiver.accept(topic, Arrays.copyOfRange(packet, start, count));
        } else {
            throw new IOException("Unexpected MQTT packet");
        }
    }

    @Override
    public void close() {
        stop(new IOException("MQTT closed"));
    }

    private void stop(Throwable cause) {
        if (!closed.compareAndSet(false, true)) return;
        boolean interrupted = Thread.interrupted();
        try {
            subscribed.completeExceptionally(cause);
            outgoing.clear();
            outgoing.offer(new byte[0]); // Wake poll() while transport shutdown releases blocking I/O
            if (transport != null) {
                transport.close();
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    interface Output {
        void write(byte[] packet) throws IOException, InterruptedException;
    }
}
