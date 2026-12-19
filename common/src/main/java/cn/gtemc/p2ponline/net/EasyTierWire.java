package cn.gtemc.p2ponline.net;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

final class EasyTierWire {
    static final int DATA = 1;
    static final int HANDSHAKE = 2;
    static final int PING = 4;
    static final int PONG = 5;

    private static final int HEADER = 16;
    private static final int TCP_MTU = 2000;
    private static final int TYPE_OFFSET = 12;
    private static final int LENGTH_OFFSET = 16;
    private static final int ENCRYPTED = 1;
    private static final int COMPRESSED = 16;
    private static final int MAGIC = 0xd1e1a5e1;
    private static final int VERSION = 1;
    private static final int DIGEST_SIZE = 32;

    static byte[] frame(int from, int to, int type, byte[] payload) {
        if (payload.length > TCP_MTU - HEADER || type < 1 || type > 255) {
            throw new IllegalArgumentException("Invalid EasyTier frame");
        }
        int size = HEADER + payload.length;
        return ByteBuffer.allocate(4 + size).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(size).putInt(from).putInt(to).put((byte) type)
                .put((byte) 0).put((byte) 1).put((byte) 0) // flags, forward counter, reserved
                .putInt(payload.length).put(payload).array();
    }

    static final class Packet {
        final int from;
        final int to;
        final int type;
        final int flags;
        final byte[] payload;
        private final byte[] header;

        private Packet(ByteBuffer header, byte[] payload) {
            this.header = header.array();
            from = header.getInt();
            to = header.getInt();
            type = header.get() & 255;
            flags = header.get() & 255;
            this.payload = payload;
        }
    }

    static Packet read(DataInputStream in) throws IOException {
        ByteBuffer header = ByteBuffer.allocate(4 + HEADER).order(ByteOrder.LITTLE_ENDIAN);
        in.readFully(header.array(), 0, 4);
        int size = header.getInt();
        if (size < HEADER || size > TCP_MTU) throw new IOException("Invalid EasyTier frame size");
        in.readFully(header.array(), 4, HEADER);
        Packet packet = new Packet(header, new byte[size - HEADER]);
        if (packet.type == 0) throw new IOException("Invalid EasyTier packet type");
        // The header holds the uncompressed plaintext length.
        if ((packet.flags & (ENCRYPTED | COMPRESSED)) == 0 && header.getInt(LENGTH_OFFSET) != packet.payload.length) {
            throw new IOException("Invalid EasyTier payload size");
        }
        in.readFully(packet.payload);
        return packet;
    }

    // PONG keeps the original peer IDs.
    static byte[] pong(Packet packet) {
        if (packet.type != PING) throw new IllegalArgumentException("Expected EasyTier ping");
        return ByteBuffer.allocate(packet.header.length + packet.payload.length)
                .put(packet.header).put(packet.payload).put(TYPE_OFFSET, (byte) PONG).array();
    }

    static byte[] handshake(int from, String network, byte[] digest) {
        if (from == 0 || network.length() > TCP_MTU || digest.length != DIGEST_SIZE) {
            throw new IllegalArgumentException("Invalid EasyTier handshake");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(8);
        writeVarint(out, MAGIC);
        out.write(16);
        writeVarint(out, from);
        out.write(24);
        writeVarint(out, VERSION);
        if (!network.isEmpty()) {
            byte[] name = network.getBytes(StandardCharsets.UTF_8);
            out.write(42);
            writeVarint(out, name.length);
            out.write(name, 0, name.length);
        }
        out.write(50);
        out.write(DIGEST_SIZE);
        out.write(digest, 0, digest.length);
        return frame(from, 0, HANDSHAKE, out.toByteArray());
    }

    static int serverId(Packet packet, int localId) throws IOException {
        if (packet.type != HANDSHAKE || packet.flags != 0 || (packet.to != 0 && packet.to != localId)) {
            throw new IOException("Unexpected EasyTier handshake packet");
        }
        ByteBuffer in = ByteBuffer.wrap(packet.payload);
        int magic = 0, id = 0, version = 0, digestSize = 0;
        while (in.hasRemaining()) {
            int tag = uint32(in);
            switch (tag) {
                case 8: magic = uint32(in); break;
                case 16: id = uint32(in); break;
                case 24: version = uint32(in); break;
                case 34: // features
                case 42: // network_name
                    StandardCharsets.UTF_8.newDecoder().decode(take(in, uint32(in)));
                    break;
                case 50:
                    digestSize = uint32(in);
                    take(in, digestSize);
                    break;
                default:
                    skipUnknown(in, tag);
            }
        }
        if (magic != MAGIC || version != VERSION || id == 0 || id != packet.from || digestSize != DIGEST_SIZE) {
            throw new IOException("Invalid EasyTier handshake");
        }
        if (id == localId) throw new IOException("EasyTier peer ID conflict");
        return id;
    }

    static void writeVarint(ByteArrayOutputStream out, int value) {
        writeVarint(out, Integer.toUnsignedLong(value));
    }

    static void writeVarint(ByteArrayOutputStream out, long value) {
        while ((value & ~127L) != 0) {
            out.write(((int) value & 127) | 128);
            value >>>= 7;
        }
        out.write((int) value);
    }

    static long varint(ByteBuffer in) throws IOException {
        long value = 0;
        for (int shift = 0; shift < 64 && in.hasRemaining(); shift += 7) {
            int b = in.get() & 255;
            if (shift == 63 && b > 1) break;
            value |= (long) (b & 127) << shift;
            if (b < 128) return value;
        }
        throw new IOException("Invalid EasyTier varint");
    }

    static int uint32(ByteBuffer in) throws IOException {
        long value = varint(in);
        if (value < 0 || value > 0xffffffffL) throw new IOException("Invalid EasyTier uint32");
        return (int) value;
    }

    static ByteBuffer take(ByteBuffer in, int size) throws IOException {
        if (size < 0 || size > in.remaining()) throw new IOException("Invalid EasyTier field size");
        ByteBuffer field = in.slice();
        field.limit(size);
        in.position(in.position() + size);
        return field;
    }

    private static void skipUnknown(ByteBuffer in, int tag) throws IOException {
        if ((tag >>> 3) <= 6) throw new IOException("Invalid EasyTier handshake field");
        switch (tag & 7) {
            case 0: varint(in); break;
            case 1: take(in, 8); break;
            case 2: take(in, uint32(in)); break;
            case 5: take(in, 4); break;
            default: throw new IOException("Invalid EasyTier field type");
        }
    }
}
