package org.cleanpipe.extractor.services.youtube;

import org.cleanpipe.extractor.exceptions.ParsingException;

import javax.annotation.Nonnull;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Arrays;
import java.util.Base64;

/**
 * Signs remote config documents with a throwaway Ed25519 key pair for tests, and installs
 * its public key as the trusted one. {@link #uninstallTestKey()} restores the embedded key.
 */
final class SignedRemoteConfig {

    private static final KeyPair KEY_PAIR = generate();

    private SignedRemoteConfig() {
    }

    private static KeyPair generate() {
        try {
            return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        } catch (final Exception e) {
            throw new IllegalStateException("Ed25519 not available in the test JVM", e);
        }
    }

    static void installTestKey() {
        final byte[] encoded = KEY_PAIR.getPublic().getEncoded();
        // SubjectPublicKeyInfo for Ed25519 ends with the raw 32-byte key.
        YoutubeRemoteConfig.setTrustedPublicKeyForTest(
                Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length));
    }

    static void uninstallTestKey() {
        YoutubeRemoteConfig.setTrustedPublicKeyForTest(null);
    }

    @Nonnull
    static String sign(@Nonnull final String json) {
        try {
            final Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(KEY_PAIR.getPrivate());
            signer.update(json.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signer.sign());
        } catch (final Exception e) {
            throw new IllegalStateException("Could not sign the test remote config", e);
        }
    }

    static boolean apply(@Nonnull final String json) throws ParsingException {
        return YoutubeRemoteConfig.apply(json, sign(json));
    }
}
