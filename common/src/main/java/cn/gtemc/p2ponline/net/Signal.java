package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.util.regex.Pattern;

interface Signal extends AutoCloseable {
    String TOPIC_PREFIX = "p2ponline/v1/";
    Pattern TOPIC = Pattern.compile(TOPIC_PREFIX + "[0-9a-f]{64}");

    // Only discovery packets go through signaling services. Room authenticates them on receipt
    static boolean valid(byte[] data, boolean fromHost) {
        if (data == null || data.length < 61 || data.length > 352) {
            return false;
        }
        return fromHost ? data[32] == RoomCode.ANSWER : data[32] == RoomCode.QUERY || data[32] == Wire.HELLO;
    }

    static boolean validTopic(String topic) {
        return topic != null && TOPIC.matcher(topic).matches();
    }

    static String hex(byte[] bytes) {
        String alphabet = "0123456789abcdef";
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(alphabet.charAt(b >> 4 & 15)).append(alphabet.charAt(b & 15));
        }
        return out.toString();
    }

    static byte[] unhex(String value) throws IOException {
        if (value == null || (value.length() & 1) != 0) {
            throw new IOException("Invalid hex length");
        }
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < value.length(); i++) {
            int nibble = "0123456789abcdef".indexOf(value.charAt(i));
            if (nibble < 0) throw new IOException("Invalid hex digit");
            result[i >> 1] = (byte) (result[i >> 1] << 4 | nibble);
        }
        return result;
    }

    boolean isOpen();

    void send(String topic, byte[] data) throws IOException;

    // Mailboxes may broadcast sealed replies while addressable services answer one peer
    default void reply(String topic, byte[] to, byte[] data) throws IOException {
        send(topic, data);
    }

    @Override
    void close();
}
