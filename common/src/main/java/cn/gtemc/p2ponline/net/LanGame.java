package cn.gtemc.p2ponline.net;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

final class LanGame {
    private LanGame() {
    }

    // Only bridge a Java Edition LAN game on loopback
    static InetSocketAddress local(int port) {
        return new InetSocketAddress("127.0.0.1", port);
    }

    static Socket connect(int port) throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(local(port), 1500);
            return socket;
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    // Server List Ping uses the same status handshake since 1.7
    static boolean running(int port) {
        try (Socket socket = connect(port)) {
            socket.setSoTimeout(3000);
            ByteArrayOutputStream handshake = new ByteArrayOutputStream();
            DataOutputStream body = new DataOutputStream(handshake);
            body.writeByte(0);
            body.write(new byte[]{-1, -1, -1, -1, 15}); // VarInt -1, status query
            body.writeByte(9);
            body.writeBytes("127.0.0.1");
            body.writeShort(port);
            body.writeByte(1);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.writeByte(handshake.size());
            handshake.writeTo(out);
            out.writeShort(0x0100);
            out.flush();
            DataInputStream in = new DataInputStream(socket.getInputStream());
            int packet = varInt(in);
            if (packet < 3 || packet > 131072 || varInt(in) != 0) {
                return false;
            }
            int size = varInt(in);
            if (size < 2 || size >= packet) return false;
            byte[] json = new byte[size];
            in.readFully(json);
            String text = new String(json, StandardCharsets.UTF_8).trim();
            return text.startsWith("{") && text.contains("\"version\"") && text.contains("\"description\"");
        } catch (IOException e) {
            return false;
        }
    }

    private static int varInt(DataInputStream in) throws IOException {
        int value = 0;
        for (int shift = 0; shift <= 28; shift += 7) {
            int b = in.readUnsignedByte();
            value |= (b & 127) << shift;
            if (b < 128) return value;
        }
        throw new IOException("Invalid status frame");
    }
}
