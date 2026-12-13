package org.cleanpipe.extractor.services.youtube;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/**
 * Verifies Ed25519 signatures (RFC 8032) using only {@link BigInteger} arithmetic, so it
 * works on every platform this library runs on (the platform Ed25519 provider is not in
 * the oldest supported Android versions). Verification of a short document is rare — at
 * most once per application start — so the constant-time-safety and speed of a native
 * provider are not needed. Signing is done by whoever publishes the remote config.
 */
final class Ed25519Verifier {

    private static final BigInteger Q =
            BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    private static final BigInteger L = BigInteger.ONE.shiftLeft(252)
            .add(new BigInteger("27742317777372353535851937790883648493"));
    private static final BigInteger D = BigInteger.valueOf(-121665)
            .multiply(BigInteger.valueOf(121666).modInverse(Q)).mod(Q);
    private static final BigInteger I = BigInteger.valueOf(2)
            .modPow(Q.subtract(BigInteger.ONE).divide(BigInteger.valueOf(4)), Q);
    private static final BigInteger BASE_X;
    private static final BigInteger BASE_Y;

    static {
        BASE_Y = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(Q)).mod(Q);
        BASE_X = xRecover(BASE_Y);
    }

    private Ed25519Verifier() {
    }

    /**
     * @param publicKey the 32-byte Ed25519 public key
     * @param message   the signed message bytes
     * @param signature the 64-byte signature
     * @return whether the signature is valid for this key and message
     */
    static boolean verify(final byte[] publicKey, final byte[] message, final byte[] signature) {
        if (publicKey.length != 32 || signature.length != 64) {
            return false;
        }
        try {
            final BigInteger[] base = {BASE_X, BASE_Y};
            final BigInteger[] publicPoint = decodePoint(publicKey);
            final BigInteger[] rPoint = decodePoint(Arrays.copyOf(signature, 32));
            if (publicPoint == null || rPoint == null) {
                return false;
            }
            final BigInteger s = decodeLittleEndian(signature, 32, 32);
            if (s.compareTo(L) >= 0) {
                return false;
            }
            final byte[] hashInput = new byte[32 + 32 + message.length];
            System.arraycopy(signature, 0, hashInput, 0, 32);
            System.arraycopy(publicKey, 0, hashInput, 32, 32);
            System.arraycopy(message, 0, hashInput, 64, message.length);
            final BigInteger h = decodeLittleEndian(
                    MessageDigest.getInstance("SHA-512").digest(hashInput), 0, 64);

            final BigInteger[] left = scalarmult(base, s);
            final BigInteger[] right = add(rPoint, scalarmult(publicPoint, h));
            return left[0].equals(right[0]) && left[1].equals(right[1]);
        } catch (final NoSuchAlgorithmException e) {
            // SHA-512 is guaranteed on every Java platform; treat its absence as invalid.
            return false;
        }
    }

    private static BigInteger xRecover(final BigInteger y) {
        final BigInteger xx = y.multiply(y).subtract(BigInteger.ONE)
                .multiply(inv(D.multiply(y).multiply(y).add(BigInteger.ONE))).mod(Q);
        BigInteger x = xx.modPow(Q.add(BigInteger.valueOf(3)).divide(BigInteger.valueOf(8)), Q);
        if (!x.multiply(x).subtract(xx).mod(Q).equals(BigInteger.ZERO)) {
            x = x.multiply(I).mod(Q);
        }
        if (x.testBit(0)) {
            x = Q.subtract(x);
        }
        return x;
    }

    private static BigInteger inv(final BigInteger x) {
        return x.mod(Q).modInverse(Q);
    }

    // Twisted Edwards addition for -x^2 + y^2 = 1 + d*x^2*y^2 (a = -1).
    private static BigInteger[] add(final BigInteger[] p, final BigInteger[] q) {
        final BigInteger x1 = p[0];
        final BigInteger y1 = p[1];
        final BigInteger x2 = q[0];
        final BigInteger y2 = q[1];
        final BigInteger t = D.multiply(x1).multiply(x2).multiply(y1).multiply(y2).mod(Q);
        final BigInteger x3 = x1.multiply(y2).add(y1.multiply(x2))
                .multiply(inv(BigInteger.ONE.add(t))).mod(Q);
        final BigInteger y3 = y1.multiply(y2).add(x1.multiply(x2))
                .multiply(inv(BigInteger.ONE.subtract(t))).mod(Q);
        return new BigInteger[]{x3, y3};
    }

    private static BigInteger[] scalarmult(final BigInteger[] point, final BigInteger e) {
        if (e.equals(BigInteger.ZERO)) {
            return new BigInteger[]{BigInteger.ZERO, BigInteger.ONE};
        }
        final BigInteger[] q = scalarmult(point, e.shiftRight(1));
        final BigInteger[] doubled = add(q, q);
        return e.testBit(0) ? add(doubled, point) : doubled;
    }

    private static BigInteger[] decodePoint(final byte[] encoded) {
        final BigInteger y = decodeLittleEndian(encoded, 0, 32)
                .and(BigInteger.ONE.shiftLeft(255).subtract(BigInteger.ONE));
        final boolean sign = (encoded[31] & 0x80) != 0;
        if (y.compareTo(Q) >= 0) {
            return null;
        }
        BigInteger x = xRecover(y);
        if (x.testBit(0) != sign) {
            x = Q.subtract(x);
        }
        final BigInteger point = y.multiply(y).subtract(x.multiply(x));
        final BigInteger curve = BigInteger.ONE
                .add(D.multiply(x).multiply(x).multiply(y).multiply(y)).mod(Q);
        if (!point.mod(Q).equals(curve)) {
            return null;
        }
        return new BigInteger[]{x, y};
    }

    private static BigInteger decodeLittleEndian(final byte[] bytes, final int offset,
                                                 final int length) {
        final byte[] reversed = new byte[length];
        for (int i = 0; i < length; i++) {
            reversed[i] = bytes[offset + length - 1 - i];
        }
        return new BigInteger(1, reversed);
    }
}
