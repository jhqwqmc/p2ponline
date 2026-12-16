package cn.gtemc.p2ponline.net;

import net.i2p.crypto.eddsa.EdDSAEngine;
import net.i2p.crypto.eddsa.EdDSAPublicKey;
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable;
import net.i2p.crypto.eddsa.spec.EdDSAPublicKeySpec;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

final class Wire {
    static final byte HELLO = 1;
    static final byte WELCOME = 2;
    static final byte FRAME = 3;
    // Direct and relayed packets share the same authenticated v1 format
    private static final byte[] CONTEXT = "p2ponline/v1".getBytes(StandardCharsets.US_ASCII);
    private static final int HEADER = 1 + 32 + 12;

    static KeyPair ephemeral() throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    private static Cipher aes(int action, byte[] key, byte[] nonce) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(action, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        c.updateAAD(CONTEXT);
        return c;
    }

    static byte[] hello(Invite invite, byte[] guest, KeyPair key, List<InetSocketAddress> addresses)
            throws GeneralSecurityException {
        ByteBuffer body = ByteBuffer.allocate(128).put(key.getPublic().getEncoded());
        Invite.putAddresses(body, addresses);
        return handshake(HELLO, invite, guest, Arrays.copyOf(body.array(), body.position()));
    }

    static byte[] welcome(Invite invite, KeyPair identity, byte[] hello, KeyPair key)
            throws GeneralSecurityException {
        byte[] encoded = key.getPublic().getEncoded();
        EdDSAEngine signer = new EdDSAEngine();
        signer.initSign(identity.getPrivate());
        signer.update(CONTEXT);
        signer.update(hello);
        signer.update(encoded);
        return handshake(WELCOME, invite, invite.host,
                ByteBuffer.allocate(encoded.length + 64).put(encoded).put(signer.sign()).array());
    }

    private static byte[] handshake(byte kind, Invite invite, byte[] sender, byte[] body)
            throws GeneralSecurityException {
        byte[] nonce = Invite.random(12);
        ByteBuffer packet = ByteBuffer.allocate(HEADER + body.length + 16).put(kind).put(sender).put(nonce);
        Cipher c = aes(Cipher.ENCRYPT_MODE, invite.secret, nonce);
        c.updateAAD(invite.host);
        c.updateAAD(packet.array(), 0, HEADER);
        return packet.put(c.doFinal(body)).array();
    }

    static Offer read(Invite invite, byte[] packet, byte[] sentHello, Predicate<InetAddress> accepts)
            throws GeneralSecurityException {
        int keyLength = 91; // X.509 SubjectPublicKeyInfo, uncompressed P-256
        if (packet.length < HEADER + keyLength + 16 || packet.length > 256) {
            throw new IllegalArgumentException();
        }
        byte[] sender = Arrays.copyOfRange(packet, 1, 33);
        Cipher c = aes(Cipher.DECRYPT_MODE, invite.secret, Arrays.copyOfRange(packet, 33, HEADER));
        c.updateAAD(invite.host);
        c.updateAAD(packet, 0, HEADER);
        ByteBuffer body = ByteBuffer.wrap(c.doFinal(packet, HEADER, packet.length - HEADER));
        byte[] key = new byte[keyLength];
        body.get(key);
        if (packet[0] == WELCOME) {
            if (sentHello == null || !Arrays.equals(sender, invite.host) || body.remaining() != 64) {
                throw new IllegalArgumentException();
            }
            EdDSAEngine verifier = new EdDSAEngine();
            verifier.initVerify(new EdDSAPublicKey(new EdDSAPublicKeySpec(invite.host,
                    EdDSANamedCurveTable.getByName("Ed25519"))));
            verifier.update(CONTEXT);
            verifier.update(sentHello);
            verifier.update(key);
            byte[] signature = new byte[64];
            body.get(signature);
            if (!verifier.verify(signature)) {
                throw new GeneralSecurityException("Invalid host signature");
            }
        } else if (packet[0] != HELLO || sentHello != null) {
            throw new IllegalArgumentException();
        }
        return new Offer(sender, key, Invite.addresses(body, accepts));
    }

    private static byte[] mac(byte[] key, byte[]... parts) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        for (byte[] part : parts) {
            mac.update(part);
        }
        return mac.doFinal();
    }

    static final class Offer {
        final byte[] sender;
        final byte[] key;
        final List<InetSocketAddress> addresses;

        Offer(byte[] sender, byte[] key, List<InetSocketAddress> addresses) {
            this.sender = sender;
            this.key = key;
            this.addresses = addresses;
        }
    }

    // Each guest gets a fresh ECDH exchange, including on rejoin
    static final class Channel {
        final long tag;
        private final byte[] tx;
        private final byte[] rx;
        private long sequence;
        private long highest;
        private long seen;

        Channel(Invite invite, byte[] guest, KeyPair local, byte[] remote, boolean host)
                throws GeneralSecurityException {
            KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
            agreement.init(local.getPrivate());
            agreement.doPhase(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(remote)), true);
            // The first HKDF-SHA256 block binds both identities and supplies two AES-128 keys
            byte[] prk = mac(invite.secret, agreement.generateSecret());
            byte[] keys = mac(prk, CONTEXT, invite.host, guest, new byte[]{1});
            tag = ByteBuffer.wrap(mac(prk, keys, CONTEXT, invite.host, guest, new byte[]{2})).getLong();
            tx = Arrays.copyOfRange(keys, host ? 0 : 16, host ? 16 : 32);
            rx = Arrays.copyOfRange(keys, host ? 16 : 0, host ? 32 : 16);
        }

        private static byte[] nonce(long sequence) {
            return ByteBuffer.allocate(12).putInt(0).putLong(sequence).array();
        }

        synchronized byte[] seal(byte type, byte[] data) throws GeneralSecurityException {
            long n = ++sequence;
            ByteBuffer out = ByteBuffer.allocate(17 + 1 + data.length + 16).put(FRAME).putLong(tag).putLong(n);
            Cipher c = aes(Cipher.ENCRYPT_MODE, tx, nonce(n));
            c.updateAAD(out.array(), 0, 17);
            return out.put(c.doFinal(ByteBuffer.allocate(1 + data.length).put(type).put(data).array())).array();
        }

        // The room thread updates the replay window only after authentication
        byte[] open(byte[] packet) throws GeneralSecurityException {
            if (packet.length < 34 || packet[0] != FRAME || ByteBuffer.wrap(packet).getLong(1) != tag) {
                return null;
            }
            long n = ByteBuffer.wrap(packet).getLong(9);
            if (n <= 0 || n <= highest - 64 || (n <= highest && (seen & (1L << (highest - n))) != 0)) {
                return null;
            }
            Cipher c = aes(Cipher.DECRYPT_MODE, rx, nonce(n));
            c.updateAAD(packet, 0, 17);
            byte[] plain = c.doFinal(packet, 17, packet.length - 17);
            if (n > highest) {
                seen = n - highest >= 64 ? 0 : seen << (n - highest);
                highest = n;
            }
            seen |= 1L << (highest - n);
            return plain;
        }
    }
}
