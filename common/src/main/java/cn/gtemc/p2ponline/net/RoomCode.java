package cn.gtemc.p2ponline.net;

import net.i2p.crypto.eddsa.EdDSAPrivateKey;
import net.i2p.crypto.eddsa.EdDSAPublicKey;
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable;
import net.i2p.crypto.eddsa.spec.EdDSAPrivateKeySpec;
import net.i2p.crypto.eddsa.spec.EdDSAPublicKeySpec;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.function.Predicate;

final class RoomCode {
    static final byte QUERY = 4;
    static final byte ANSWER = 5;
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";
    final KeyPair mailbox;
    final byte[] address;
    private final SecretKeySpec key;

    RoomCode(String value) throws GeneralSecurityException {
        if (!valid(value)) throw new IllegalArgumentException();
        // The rendezvous address stays independent of the host signing key
        byte[] seed = derive("mailbox", value);
        EdDSAPrivateKeySpec secret = new EdDSAPrivateKeySpec(seed, EdDSANamedCurveTable.getByName("Ed25519"));
        mailbox = new KeyPair(new EdDSAPublicKey(new EdDSAPublicKeySpec(secret.getA(), secret.getParams())),
                new EdDSAPrivateKey(secret));
        address = IrohRelay.publicId(mailbox);
        key = new SecretKeySpec(Arrays.copyOf(derive("envelope", value), 16), "AES");
    }

    static String generate() {
        StringBuilder value = new StringBuilder(Room.CODE_LENGTH);
        while (value.length() < Room.CODE_LENGTH) {
            value.append(ALPHABET.charAt(Invite.RANDOM.nextInt(ALPHABET.length())));
        }
        return value.toString();
    }

    static boolean valid(String value) {
        return value != null && value.length() == Room.CODE_LENGTH && value.matches("[a-z0-9]+");
    }

    private static byte[] derive(String purpose, String code) throws GeneralSecurityException {
        return MessageDigest.getInstance("SHA-256").digest(
                ("p2ponline/v2/" + purpose + "/" + code).getBytes(StandardCharsets.US_ASCII));
    }

    byte[] query(byte[] guest) throws GeneralSecurityException {
        return seal(QUERY, guest, new byte[0]);
    }

    byte[] answer(byte[] guest, byte[] query, Invite invite) throws GeneralSecurityException {
        if (query.length != 29) throw new IllegalArgumentException();
        open(QUERY, guest, query);
        return seal(ANSWER, guest, invite.encode().getBytes(StandardCharsets.US_ASCII));
    }

    Invite resolve(byte[] guest, byte[] sender, byte[] packet, Predicate<InetAddress> accepts) throws GeneralSecurityException {
        Invite invite = Invite.parse(new String(open(ANSWER, guest, packet), StandardCharsets.US_ASCII), accepts);
        if (!Arrays.equals(sender, invite.host)) {
            throw new GeneralSecurityException("Unexpected host");
        }
        return invite;
    }

    private Cipher cipher(int mode, byte kind, byte[] guest, byte[] nonce) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(address);
        cipher.updateAAD(guest);
        cipher.updateAAD(new byte[]{kind});
        return cipher;
    }

    private byte[] seal(byte kind, byte[] guest, byte[] plain) throws GeneralSecurityException {
        byte[] nonce = Invite.random(12);
        return ByteBuffer.allocate(29 + plain.length).put(kind).put(nonce)
                .put(cipher(Cipher.ENCRYPT_MODE, kind, guest, nonce).doFinal(plain)).array();
    }

    private byte[] open(byte kind, byte[] guest, byte[] packet) throws GeneralSecurityException {
        if (packet.length < 29 || packet.length > 180 || packet[0] != kind) {
            throw new IllegalArgumentException();
        }
        return cipher(Cipher.DECRYPT_MODE, kind, guest, Arrays.copyOfRange(packet, 1, 13))
                .doFinal(packet, 13, packet.length - 13);
    }
}
