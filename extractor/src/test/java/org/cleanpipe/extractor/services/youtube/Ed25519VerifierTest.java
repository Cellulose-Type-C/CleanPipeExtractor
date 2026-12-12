package org.cleanpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Arrays;
import java.util.HexFormat;

/** RFC 8032 TEST 1 and JDK-provider interop for the pure-Java verifier. */
class Ed25519VerifierTest {

    private static byte[] hex(final String value) {
        return HexFormat.of().parseHex(value);
    }

    @Test
    void rfc8032TestVectorVerifies() {
        // RFC 8032 section 7.1, TEST 1: empty message.
        assertTrue(Ed25519Verifier.verify(
                hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"),
                new byte[0],
                hex("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb882"
                        + "1590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b")));
    }

    @Test
    void signaturesFromTheJdkProviderVerify() throws Exception {
        final KeyPair keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        final byte[] encoded = keyPair.getPublic().getEncoded();
        final byte[] publicKey = Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length);

        for (final String message : new String[]{"", "hello", "{\"schemaVersion\":1}"}) {
            final Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(keyPair.getPrivate());
            signer.update(message.getBytes(StandardCharsets.UTF_8));
            final byte[] signature = signer.sign();

            assertTrue(Ed25519Verifier.verify(
                    publicKey, message.getBytes(StandardCharsets.UTF_8), signature),
                    "message: " + message);
            assertFalse(Ed25519Verifier.verify(
                    publicKey, (message + "x").getBytes(StandardCharsets.UTF_8), signature),
                    "tampered message must not verify: " + message);
        }
    }

    @Test
    void garbageIsRejected() {
        final byte[] publicKey =
                hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a");
        assertFalse(Ed25519Verifier.verify(publicKey, new byte[0], hex("00".repeat(64))));
        assertFalse(Ed25519Verifier.verify(new byte[31], new byte[0], hex("00".repeat(64))));
        assertFalse(Ed25519Verifier.verify(publicKey, new byte[0], new byte[63]));
    }
}
