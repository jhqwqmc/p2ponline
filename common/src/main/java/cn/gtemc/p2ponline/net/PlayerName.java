package cn.gtemc.p2ponline.net;

// The guest supplies the name for display. It cannot establish identity
final class PlayerName {
    private static final int MAX_HANDSHAKE = 4096;
    private static final int MAX_LOGIN = 8192;
    private Step step = Step.HANDSHAKE_SIZE;
    private int remaining;
    private int protocolBytes;
    private int written;
    private int low = -1;
    private char[] name;

    private static boolean safe(int c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_';
    }

    boolean done() {
        return step == Step.DONE;
    }

    String accept(byte[] data, int off, int len) {
        if (done()) return null;
        if (data == null || off < 0 || len < 0 || off > data.length - len) {
            return stop(false);
        }

        int end = off + len;
        while (off < end) {
            // Skip the host, port and trailing bytes by length alone
            if (step == Step.ENDPOINT || step == Step.TAIL) {
                int skip = Math.min(remaining, end - off);
                off += skip;
                remaining -= skip;
                if (remaining != 0) return null;
                if (step == Step.TAIL) return stop(true);
                step = Step.INTENT;
                continue;
            }

            int value = data[off++] & 255;
            if (step == Step.HANDSHAKE_SIZE || step == Step.LOGIN_SIZE || step == Step.HOST_SIZE) {
                if (step == Step.HOST_SIZE && --remaining < 3) return stop(false);
                // All supported lengths fit in two canonical VarInt bytes
                if (low >= 0) {
                    if (value == 0 || value >= 128) return stop(false);
                    value = low | (value << 7);
                    low = -1;
                } else if (value >= 128) {
                    // A second length byte implies at least 128 bytes before the port and intent
                    if (step == Step.HOST_SIZE && remaining < 1 + 128 + 3) return stop(false);
                    low = value & 127;
                    continue;
                }
            }

            switch (step) {
                case HANDSHAKE_SIZE:
                    if (value < 6 || value > MAX_HANDSHAKE) return stop(false);
                    remaining = value;
                    step = Step.HANDSHAKE_ID;
                    break;
                case HANDSHAKE_ID:
                    if (value != 0) return stop(false);
                    remaining--;
                    step = Step.PROTOCOL;
                    break;
                case PROTOCOL:
                    // Skip the positive VarInt without retaining the protocol version
                    if (--remaining < (value < 128 ? 4 : 5)) {
                        return stop(false);
                    }
                    if (value == 0 || (++protocolBytes == 5 && value > 7)) {
                        return stop(false);
                    }
                    if (value < 128) {
                        step = Step.HOST_SIZE;
                    }
                    break;
                case HOST_SIZE:
                    if (remaining != value + 3) return stop(false);
                    remaining = value + 2;
                    step = Step.ENDPOINT;
                    break;
                case INTENT:
                    if (value != 2) return stop(false);
                    step = Step.LOGIN_SIZE;
                    break;
                case LOGIN_SIZE:
                    if (value < 3 || value > MAX_LOGIN) return stop(false);
                    remaining = value - 2; // Single-byte packet ID and bounded name length
                    step = Step.LOGIN_ID;
                    break;
                case LOGIN_ID:
                    if (value != 0) return stop(false);
                    step = Step.NAME_SIZE;
                    break;
                case NAME_SIZE:
                    if (value < 1 || value > 16 || value > remaining) {
                        return stop(false);
                    }
                    name = new char[value];
                    remaining -= value;
                    step = Step.NAME;
                    break;
                case NAME:
                    if (!safe(value)) return stop(false);
                    name[written++] = (char) value;
                    if (written == name.length) {
                        if (remaining == 0) return stop(true);
                        step = Step.TAIL;
                    }
                    break;
                default:
                    return stop(false);
            }
        }
        return null;
    }

    private String stop(boolean complete) {
        step = Step.DONE;
        String result = complete ? new String(name) : null;
        name = null;
        return result;
    }

    private enum Step {
        HANDSHAKE_SIZE, HANDSHAKE_ID, PROTOCOL, HOST_SIZE, ENDPOINT, INTENT,
        LOGIN_SIZE, LOGIN_ID, NAME_SIZE, NAME, TAIL, DONE
    }
}
