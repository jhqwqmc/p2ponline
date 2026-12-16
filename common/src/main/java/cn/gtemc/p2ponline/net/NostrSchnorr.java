package cn.gtemc.p2ponline.net;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

// This BIP-340 implementation uses variable-time BigInteger arithmetic on secp256k1
// Use only short-lived random relay identities independent of room keys
final class NostrSchnorr {
    private static final BigInteger P = new BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F", 16);
    private static final BigInteger N = new BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16);
    private static final Point G = new Point(
            new BigInteger("79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798", 16),
            new BigInteger("483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8", 16), ONE);
    private static final Point INFINITY = new Point(ONE, ONE, ZERO);

    private final BigInteger secret;
    private final byte[] pubkey;

    NostrSchnorr(BigInteger scalar) {
        if (scalar.signum() <= 0 || scalar.compareTo(N) >= 0) {
            throw new IllegalArgumentException();
        }
        Point key = generatorMultiple(scalar);
        secret = key.y.testBit(0) ? N.subtract(scalar) : scalar;
        pubkey = bytes(key.x);
    }

    static NostrSchnorr generate() {
        BigInteger scalar;
        do {
            scalar = new BigInteger(256, Invite.RANDOM);
        } while (scalar.signum() == 0 || scalar.compareTo(N) >= 0);
        return new NostrSchnorr(scalar);
    }

    static boolean verify(byte[] pubkey, byte[] message, byte[] signature) {
        if (pubkey.length != 32 || signature.length != 64) return false;
        byte[] r = Arrays.copyOf(signature, 32);
        BigInteger rx = new BigInteger(1, r);
        BigInteger s = new BigInteger(1, Arrays.copyOfRange(signature, 32, 64));
        if (rx.compareTo(P) >= 0 || s.compareTo(N) >= 0) return false;
        BigInteger x = new BigInteger(1, pubkey);
        if (x.compareTo(P) >= 0) return false;
        BigInteger c = square(x).multiply(x).add(BigInteger.valueOf(7)).mod(P);
        BigInteger y = c.modPow(P.add(ONE).shiftRight(2), P);
        if (!square(y).equals(c)) return false;
        // lift_x chooses even Y, so negate the point for sG - eP
        Point negativeKey = new Point(x, y.testBit(0) ? y : P.subtract(y), ONE);
        Point result = linear(s, challenge(r, pubkey, message), negativeKey);
        return result != INFINITY && !result.y.testBit(0) && result.x.equals(rx);
    }

    private static BigInteger challenge(byte[] r, byte[] pubkey, byte[] message) {
        return new BigInteger(1, tagged("challenge", r, pubkey, message)).mod(N);
    }

    private static byte[] bytes(BigInteger n) {
        byte[] raw = n.toByteArray();
        byte[] fixed = new byte[32];
        int count = Math.min(32, raw.length);
        System.arraycopy(raw, raw.length - count, fixed, 32 - count, count);
        return fixed;
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static byte[] tagged(String name, byte[]... parts) {
        MessageDigest hash = sha256();
        byte[] tag = hash.digest(("BIP0340/" + name).getBytes(StandardCharsets.US_ASCII));
        hash.update(tag);
        hash.update(tag);
        for (byte[] part : parts) {
            hash.update(part);
        }
        return hash.digest();
    }

    private static Point generatorMultiple(BigInteger scalar) {
        // Blind the secret scalar by a fresh multiple of the group order
        BigInteger blind = new BigInteger(64, Invite.RANDOM).setBit(64);
        return linear(scalar.add(blind.multiply(N)), ZERO, INFINITY);
    }

    // Compute aG + bQ with a shared doubling step and one final inversion
    private static Point linear(BigInteger a, BigInteger b, Point q) {
        Point result = INFINITY;
        for (int i = Math.max(a.bitLength(), b.bitLength()) - 1; i >= 0; i--) {
            result = result.twice();
            if (a.testBit(i)) {
                result = result.add(G);
            }
            if (b.testBit(i)) {
                result = result.add(q);
            }
        }
        if (result == INFINITY) return result;
        BigInteger invZ = result.z.modInverse(P);
        BigInteger invZ2 = square(invZ);
        return new Point(result.x.multiply(invZ2).mod(P), result.y.multiply(invZ2).multiply(invZ).mod(P), ONE);
    }

    private static BigInteger square(BigInteger n) {
        return n.multiply(n).mod(P);
    }

    byte[] publicKey() {
        return pubkey.clone();
    }

    byte[] sign(byte[] message, byte[] aux) {
        if (aux.length != 32) throw new IllegalArgumentException();
        byte[] t = bytes(secret);
        byte[] mask = tagged("aux", aux);
        for (int i = 0; i < t.length; i++) {
            t[i] ^= mask[i];
        }
        BigInteger k = new BigInteger(1, tagged("nonce", t, pubkey, message)).mod(N);
        if (k.signum() == 0) {
            throw new IllegalStateException("Invalid Schnorr nonce");
        }
        Point nonce = generatorMultiple(k);
        if (nonce.y.testBit(0)) {
            k = N.subtract(k);
        }
        byte[] r = bytes(nonce.x);
        BigInteger s = k.add(challenge(r, pubkey, message).multiply(secret)).mod(N);
        byte[] signature = ByteBuffer.allocate(64).put(r).put(bytes(s)).array();
        if (!verify(pubkey, message, signature)) {
            throw new IllegalStateException("Invalid Schnorr signature");
        }
        return signature;
    }

    // Jacobian coordinates (X/Z², Y/Z³). add() always receives an affine point
    private static final class Point {
        final BigInteger x;
        final BigInteger y;
        final BigInteger z;

        Point(BigInteger x, BigInteger y, BigInteger z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        Point twice() {
            if (this == INFINITY || y.signum() == 0) return INFINITY;
            BigInteger yy = square(y);
            BigInteger s = x.multiply(yy).shiftLeft(2).mod(P);
            BigInteger m = square(x).multiply(BigInteger.valueOf(3));
            BigInteger nx = square(m).subtract(s.shiftLeft(1)).mod(P);
            BigInteger ny = m.multiply(s.subtract(nx)).subtract(square(yy).shiftLeft(3)).mod(P);
            return new Point(nx, ny, y.multiply(z).shiftLeft(1).mod(P));
        }

        Point add(Point q) {
            if (this == INFINITY) return q;
            BigInteger zz = square(z);
            BigInteger h = q.x.multiply(zz).subtract(x).mod(P);
            BigInteger r = q.y.multiply(zz).multiply(z).subtract(y).mod(P);
            if (h.signum() == 0) {
                return r.signum() == 0 ? twice() : INFINITY;
            }
            BigInteger hh = square(h);
            BigInteger hhh = hh.multiply(h).mod(P);
            BigInteger v = x.multiply(hh).mod(P);
            BigInteger nx = square(r).subtract(hhh).subtract(v.shiftLeft(1)).mod(P);
            BigInteger ny = r.multiply(v.subtract(nx)).subtract(y.multiply(hhh)).mod(P);
            return new Point(nx, ny, z.multiply(h).mod(P));
        }
    }
}
