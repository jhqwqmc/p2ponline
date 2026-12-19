package cn.gtemc.p2ponline.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static cn.gtemc.p2ponline.net.EasyTierWire.*;

final class EasyTierRpc {
    static final int REQUEST = 8;
    static final int RESPONSE = 9;
    private static final int RESOLVE = 1;
    private static final int OFFER = 2;
    private static final byte[] SERVICE = "P2pOnlineSignalRpc".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] NO_COMPRESSION = {8, 1, 16, 1};

    static byte[] frame(int from, int to, String domain, long transaction, boolean request, byte[] body)
            throws IOException {
        return EasyTierWire.frame(from, to, request ? REQUEST : RESPONSE,
                encode(from, to, domain, transaction, request, body));
    }

    private static byte[] encode(int from, int to, String domain, long transaction, boolean request, byte[] body)
            throws IOException {
        boolean ack = !request && body != null && body.length == 0;
        if (transaction <= 0 || from == 0 || to == 0 || from == to || domain == null || domain.isEmpty()
                || domain.length() > Routes.MTU || !ack && !Signal.valid(body, !request)) {
            throw new IOException("Invalid EasyTier signaling RPC");
        }
        ByteArrayOutputStream descriptor = new ByteArrayOutputStream();
        bytes(descriptor, 10, domain.getBytes(StandardCharsets.UTF_8));
        bytes(descriptor, 18, SERVICE);
        bytes(descriptor, 26, SERVICE);
        descriptor.write(32);
        descriptor.write(ack || body[32] == Wire.HELLO ? OFFER : RESOLVE);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(8);
        writeVarint(out, from);
        out.write(16);
        writeVarint(out, to);
        out.write(24);
        writeVarint(out, transaction);
        bytes(out, 34, descriptor.toByteArray());
        if (!ack) {
            ByteArrayOutputStream signal = new ByteArrayOutputStream();
            bytes(signal, 10, body); // bytes envelope = 1
            ByteArrayOutputStream rpc = new ByteArrayOutputStream();
            bytes(rpc, request ? 18 : 10, signal.toByteArray()); // RpcRequest.request or RpcResponse.response
            if (request) {
                rpc.write(24);
                writeVarint(rpc, 3000); // timeout_ms
            }
            bytes(out, 42, rpc.toByteArray());
        }
        if (request) {
            out.write(48);
            out.write(1);
        }
        out.write(56);
        out.write(1); // total_pieces
        bytes(out, 82, NO_COMPRESSION);
        if (out.size() > Routes.MTU) throw new IOException("Oversized EasyTier signaling RPC");
        return out.toByteArray();
    }

    static Message decode(Packet packet, String domain) throws IOException {
        boolean request = packet.type == REQUEST;
        ByteBuffer in = ByteBuffer.wrap(packet.payload);
        if ((!request && packet.type != RESPONSE) || packet.flags != 0 || in.remaining() > Routes.MTU
                || uint32(in) != 8 || uint32(in) != packet.from || uint32(in) != 16 || uint32(in) != packet.to
                || uint32(in) != 24) {
            throw new IOException("Unexpected EasyTier signaling header");
        }
        long transaction = varint(in);
        bytes(in, 34); // RpcDescriptor
        byte[] body = new byte[0];
        if (in.hasRemaining() && in.get(in.position()) == 42) {
            ByteBuffer rpc = bytes(in, 42);
            ByteBuffer signal = bytes(rpc, request ? 18 : 10);
            ByteBuffer envelope = bytes(signal, 10);
            body = new byte[envelope.remaining()];
            envelope.get(body);
        }
        // Re-encoding detects mismatched descriptors, fragments and extra fields
        if (!Arrays.equals(packet.payload, encode(packet.from, packet.to, domain, transaction, request, body))) {
            throw new IOException("Unexpected EasyTier signaling RPC");
        }
        return new Message(transaction, body);
    }

    private static void bytes(ByteArrayOutputStream out, int tag, byte[] value) {
        out.write(tag);
        writeVarint(out, value.length);
        out.write(value, 0, value.length);
    }

    private static ByteBuffer bytes(ByteBuffer in, int tag) throws IOException {
        if (uint32(in) != tag) throw new IOException("Unexpected EasyTier signaling field");
        return take(in, uint32(in));
    }

    static final class Message {
        final long transaction;
        final byte[] body;

        private Message(long transaction, byte[] body) {
            this.transaction = transaction;
            this.body = body;
        }
    }
}
