package cn.gtemc.p2ponline.net;

import java.net.*;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.*;
import java.util.function.Predicate;
import java.util.zip.CRC32;

final class Invite {
    // These codes carry the handshake when the peers have no relay in common
    static final String ROOM = "P1-";
    static final String REPLY = "R1-";
    static final SecureRandom RANDOM = new SecureRandom();
    final byte[] host;
    final byte[] secret;
    final List<InetSocketAddress> addresses;

    Invite(byte[] host, byte[] secret, List<InetSocketAddress> addresses) {
        this.host = host;
        this.secret = secret;
        this.addresses = addresses;
    }

    static byte[] random(int n) {
        byte[] bytes = new byte[n];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    static Invite parse(String value, Predicate<InetAddress> accepts) {
        byte[] raw = decode(ROOM, value);
        if (raw.length < 52 || raw.length > 78) {
            throw new IllegalArgumentException();
        }
        CRC32 check = new CRC32();
        check.update(raw, 0, raw.length - 4);
        ByteBuffer b = ByteBuffer.wrap(raw);
        if ((int) check.getValue() != b.getInt(raw.length - 4)) {
            throw new IllegalArgumentException();
        }
        b.limit(raw.length - 4);
        byte[] host = new byte[32];
        byte[] key = new byte[16];
        b.get(host).get(key);
        return new Invite(host, key, addresses(b, accepts));
    }

    static String base64(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    static byte[] decode(String prefix, String value) {
        if (value == null || value.length() > 512 || !value.startsWith(prefix)) {
            throw new IllegalArgumentException();
        }
        byte[] bytes = Base64.getUrlDecoder().decode(value.substring(prefix.length()));
        if (!value.equals(prefix + base64(bytes))) {
            throw new IllegalArgumentException();
        }
        return bytes;
    }

    static void putAddresses(ByteBuffer b, List<InetSocketAddress> addresses) {
        for (InetSocketAddress a : addresses) {
            byte[] ip = a.getAddress().getAddress();
            b.put((byte) ip.length).put(ip).putShort((short) a.getPort());
        }
    }

    static List<InetSocketAddress> addresses(ByteBuffer b, Predicate<InetAddress> accepts) {
        List<InetSocketAddress> result = new ArrayList<>();
        while (b.hasRemaining()) {
            int n = b.get() & 255;
            if (result.size() >= 2 || (n != 4 && n != 16) || b.remaining() < n + 2) {
                throw new IllegalArgumentException();
            }
            byte[] ip = new byte[n];
            b.get(ip);
            int port = Short.toUnsignedInt(b.getShort());
            try {
                InetAddress a = InetAddress.getByAddress(ip);
                if (port < 1024 || a.getAddress().length != n || !accepts.test(a)) {
                    throw new IllegalArgumentException();
                }
                result.add(new InetSocketAddress(a, port));
            } catch (UnknownHostException e) {
                throw new IllegalArgumentException(e);
            }
        }
        return result;
    }

    // Invitations must never target arbitrary LAN or link-local services
    static boolean usable(InetAddress address) {
        if (address.isLoopbackAddress() || address.isAnyLocalAddress() || address.isSiteLocalAddress()
                || address.isLinkLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] ip = address.getAddress();
        int a = ip[0] & 255;
        int b = ip[1] & 255;
        if (address instanceof Inet6Address) return (a & 0xe0) == 0x20;
        return address instanceof Inet4Address && a > 0 && a < 224
                && !(a == 100 && b >= 64 && b <= 127) && !(a == 198 && (b == 18 || b == 19));
    }

    static InetSocketAddress ipv6(int port) {
        if (Boolean.getBoolean("java.net.preferIPv4Stack")) return null;
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback()) continue;
                for (InetAddress ip : Collections.list(nic.getInetAddresses())) {
                    if (ip instanceof Inet6Address && usable(ip)) {
                        return new InetSocketAddress(ip, port);
                    }
                }
            }
        } catch (SocketException | SecurityException ignored) {
            // IPv4 and relay paths still work without an IPv6 interface
        }
        return null;
    }

    String encode() {
        ByteBuffer b = ByteBuffer.allocate(80).put(host).put(secret);
        putAddresses(b, addresses);
        CRC32 check = new CRC32();
        check.update(b.array(), 0, b.position());
        b.putInt((int) check.getValue());
        return ROOM + base64(Arrays.copyOf(b.array(), b.position()));
    }
}
