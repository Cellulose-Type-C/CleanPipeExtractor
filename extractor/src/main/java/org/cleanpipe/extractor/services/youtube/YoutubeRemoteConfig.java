package org.cleanpipe.extractor.services.youtube;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonParserException;
import org.cleanpipe.extractor.exceptions.ParsingException;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Values of the YouTube service which can be replaced while the application is running, so that
 * what YouTube changes can be followed by publishing a file instead of releasing a new version.
 *
 * <p>
 * The extractor does not download anything itself: the application fetches the JSON document
 * from wherever it is published, and passes it to {@link #apply(String)}, which checks it and,
 * if it is valid and newer than the one in use, makes the extractor use it from then on. It is
 * meant to be applied again at each start with the last valid document, which the application
 * keeps, so that a failure to download it does not matter. Without any, the values built into the
 * extractor are used, and so they are whenever a document does not set a value.
 * </p>
 *
 * <p>
 * The document is limited to what can't do any harm: it holds version numbers and names of
 * devices, never code or addresses. What is not valid, in any way, makes the whole document be
 * rejected. Fields which are not known are ignored so that newer documents can still be read.
 * </p>
 *
 * <pre>{@code
 * {
 *   "schemaVersion": 1,
 *   "revision": 7,
 *   "player": {
 *     "chain": ["VISIONOS", "IOS", "ANDROID_VR", "ANDROID"],
 *     "accountChain": ["WEB_SAFARI", "WEB_CREATOR"],
 *     "clients": {
 *       "IOS": {
 *         "clientVersion": "20.10.4",
 *         "deviceModel": "iPhone16,2",
 *         "osVersion": "18.3.2.22D82",
 *         "androidSdkVersion": 30,
 *         "userAgent": "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 ...)",
 *         "muxedFormats": true
 *       }
 *     }
 *   }
 * }
 * }</pre>
 *
 * <ul>
 *     <li>{@code schemaVersion} is the version of this format, {@value #SCHEMA_VERSION}.</li>
 *     <li>{@code revision} grows with each document that is published. One which is not newer
 *     than the one in use is ignored, so an outdated copy of the file can't undo a newer one, and
 *     a document is replaced by publishing another with a higher revision.</li>
 *     <li>{@code player.chain} lists the clients which streams are requested from, in the order
 *     in which they are tried. Clients which it does not list are not used at all, which is how a
 *     client which YouTube broke is switched off. Names which are not known are ignored, but there
 *     must be at least one which is.</li>
 *     <li>{@code player.accountChain} is the same for the clients which take an account, which
 *     are asked for a signed in user after the others refused the video. It can be empty, to not
 *     use them at all.</li>
 *     <li>{@code player.clients} replaces what is sent for a client. A {@code userAgent} is used
 *     as it is, otherwise it is built from the other values like the official app does.</li>
 * </ul>
 */
public final class YoutubeRemoteConfig {

    /**
     * The version of the format of the document, which is the only one which is understood.
     */
    public static final int SCHEMA_VERSION = 1;

    /**
     * The size above which a document is not read, as none which is right is anywhere near it.
     */
    private static final int MAX_DOCUMENT_BYTES = 64 * 1024;

    private static final Pattern VERSION = Pattern.compile("[0-9A-Za-z][0-9A-Za-z._-]{0,31}");
    private static final Pattern DEVICE_MODEL =
            Pattern.compile("[0-9A-Za-z][0-9A-Za-z ,._-]{0,63}");
    /** Printable ASCII only, so that no header can be injected through it. */
    private static final Pattern USER_AGENT = Pattern.compile("[\\x20-\\x7E]{1,300}");

    private static final int MAX_ANDROID_SDK_VERSION = 100;

    /**
     * How far a revision may jump at once. Revisions are published sequentially, so a jump
     * of this size is never legitimate; without the bound, one document with revision
     * {@link Integer#MAX_VALUE} could pin the configuration forever.
     */
    private static final int MAX_REVISION_JUMP = 100_000;

    /**
     * The Ed25519 public key which must have signed a document for it to be used, in
     * Base64 (raw 32 bytes). The matching private key never enters this codebase; whoever
     * publishes the document signs it with it (see remote-config/README.md).
     */
    private static final String EMBEDDED_PUBLIC_KEY_BASE64 =
            "aRTsfxR+XM5zmxApu5Sv+niPGYaUY3NIS2CBW3hDc6I=";

    private static volatile byte[] trustedPublicKey =
            java.util.Base64.getDecoder().decode(EMBEDDED_PUBLIC_KEY_BASE64);

    /**
     * Replaces the trusted signer key. Only for tests, which sign their documents with a
     * key pair they generate; {@code null} restores the embedded key.
     */
    static void setTrustedPublicKeyForTest(@Nullable final byte[] rawPublicKey) {
        trustedPublicKey = rawPublicKey == null
                ? java.util.Base64.getDecoder().decode(EMBEDDED_PUBLIC_KEY_BASE64)
                : rawPublicKey.clone();
    }

    private static final YoutubeRemoteConfig NONE =
            new YoutubeRemoteConfig(-1, null, null, new EnumMap<>(YoutubePlayerClient.class));

    private static final AtomicReference<YoutubeRemoteConfig> CURRENT = new AtomicReference<>(NONE);

    private final int revision;
    @Nullable
    private final List<YoutubePlayerClient> chain;
    @Nullable
    private final List<YoutubePlayerClient> accountChain;
    @Nonnull
    private final Map<YoutubePlayerClient, YoutubeClientProfile.Override> clients;

    private YoutubeRemoteConfig(final int revision,
                                @Nullable final List<YoutubePlayerClient> chain,
                                @Nullable final List<YoutubePlayerClient> accountChain,
                                @Nonnull final Map<YoutubePlayerClient,
                                        YoutubeClientProfile.Override> clients) {
        this.revision = revision;
        this.chain = chain;
        this.accountChain = accountChain;
        this.clients = clients;
    }

    /**
     * Checks a document and, if it is valid and newer than the one in use, uses it from now on.
     *
     * <p>
     * The clients which failed before are given another chance, as the document may be what fixes
     * them.
     * </p>
     *
     * @param json the document
     * @return {@code true} if it is now in use, {@code false} if it is valid but not newer than
     * the one in use
     * @throws ParsingException if the document is not valid, in which case nothing changes
     */
    public static boolean apply(@Nonnull final String json) throws ParsingException {
        return apply(json, null);
    }

    /**
     * Checks a signed document and, if it is valid, newer and signed by the trusted key,
     * uses it from now on. The signature is Ed25519 over the exact document bytes
     * (UTF-8), Base64 encoded.
     *
     * @param json      the document
     * @param signatureBase64 the signature, or {@code null}/empty for none — unsigned
     *                        documents are refused
     * @return {@code true} if it is now in use, {@code false} if it is valid but not newer
     * @throws ParsingException if the document is not valid or not correctly signed, in
     *                          which case nothing changes
     */
    public static boolean apply(@Nonnull final String json,
                                @Nullable final String signatureBase64) throws ParsingException {
        verifySignature(json, signatureBase64);
        final YoutubeRemoteConfig config = parse(json);

        while (true) {
            final YoutubeRemoteConfig previous = CURRENT.get();
            if (config.revision <= previous.revision) {
                return false;
            }
            if (config.revision - previous.revision > MAX_REVISION_JUMP) {
                throw new ParsingException("The remote config revision jumps from "
                        + previous.revision + " to " + config.revision
                        + ", which no legitimate publication does");
            }
            if (CURRENT.compareAndSet(previous, config)) {
                break;
            }
        }

        forgetWhatWasLearnedWithTheOldValues();
        return true;
    }

    private static void verifySignature(@Nonnull final String json,
                                        @Nullable final String signatureBase64)
            throws ParsingException {
        if (signatureBase64 == null || signatureBase64.isBlank()) {
            throw new ParsingException("The remote config is not signed");
        }
        final byte[] signature;
        try {
            signature = java.util.Base64.getDecoder().decode(signatureBase64.trim());
        } catch (final IllegalArgumentException e) {
            throw new ParsingException("The remote config signature is not Base64", e);
        }
        if (!Ed25519Verifier.verify(trustedPublicKey,
                json.getBytes(StandardCharsets.UTF_8), signature)) {
            throw new ParsingException("The remote config signature does not match");
        }
    }

    /**
     * Goes back to the values which are built into the extractor.
     */
    public static void reset() {
        CURRENT.set(NONE);
        forgetWhatWasLearnedWithTheOldValues();
    }

    /**
     * @return the revision of the document in use, or {@code -1} if there is none
     */
    public static int getAppliedRevision() {
        return CURRENT.get().revision;
    }

    private static void forgetWhatWasLearnedWithTheOldValues() {
        YoutubeStreamHelper.clearClientHealth();
        YoutubeStreamHelper.clearVisitorDataCache();
    }

    /**
     * Reads and checks a document without using it.
     *
     * @param json the document
     * @return what it says
     * @throws ParsingException if the document is not valid
     */
    @Nonnull
    public static YoutubeRemoteConfig parse(@Nonnull final String json) throws ParsingException {
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_DOCUMENT_BYTES) {
            throw new ParsingException("The remote config is too big");
        }

        final JsonObject root;
        try {
            root = JsonParser.object().from(json);
        } catch (final JsonParserException e) {
            throw new ParsingException("The remote config is not a JSON object", e);
        }

        final Integer schemaVersion = readInt(root, "schemaVersion", "", 0, Integer.MAX_VALUE);
        if (schemaVersion == null || schemaVersion != SCHEMA_VERSION) {
            throw new ParsingException("The remote config has the schema version " + schemaVersion
                    + ", which is not " + SCHEMA_VERSION);
        }
        final Integer revision = readInt(root, "revision", "", 0, Integer.MAX_VALUE);
        if (revision == null) {
            throw new ParsingException("The remote config has no revision");
        }

        final JsonObject player = readObject(root, "player", "");
        if (player == null) {
            return new YoutubeRemoteConfig(revision, null, null,
                    new EnumMap<>(YoutubePlayerClient.class));
        }
        return new YoutubeRemoteConfig(revision,
                readChain(player, "chain", false),
                readChain(player, "accountChain", true),
                readClients(readObject(player, "clients", "player")));
    }

    /**
     * Reads a list of the names of clients.
     *
     * @param account whether the list is of the clients which take an account, which are not
     *                the same as the ones which do not, and can be empty to switch them off
     */
    @Nullable
    private static List<YoutubePlayerClient> readChain(@Nonnull final JsonObject player,
                                                       @Nonnull final String key,
                                                       final boolean account)
            throws ParsingException {
        final Object value = player.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> names)) {
            throw new ParsingException("player." + key + " is not a list");
        }

        final List<YoutubePlayerClient> chain = new ArrayList<>();
        for (final Object name : names) {
            if (!(name instanceof String)) {
                throw new ParsingException("player." + key + " has an entry which is not a name");
            }
            for (final YoutubePlayerClient client : YoutubePlayerClient.values()) {
                if ((client.name().equals(name) || client.getClientName().equals(name))
                        && client.requiresAccount() == account
                        && !chain.contains(client)) {
                    chain.add(client);
                }
            }
        }
        // Without any client of the first kind nothing could be played, whereas the others are
        // only an addition, which can be switched off
        if (chain.isEmpty() && !account) {
            throw new ParsingException("player." + key + " has no client which is known");
        }
        return List.copyOf(chain);
    }

    @Nonnull
    private static Map<YoutubePlayerClient, YoutubeClientProfile.Override> readClients(
            @Nullable final JsonObject clients) throws ParsingException {
        final Map<YoutubePlayerClient, YoutubeClientProfile.Override> overrides =
                new EnumMap<>(YoutubePlayerClient.class);
        if (clients == null) {
            return overrides;
        }

        for (final YoutubePlayerClient client : YoutubePlayerClient.values()) {
            final JsonObject byClientName = readObject(clients, client.getClientName(),
                    "player.clients");
            final JsonObject byEnumName = readObject(clients, client.name(),
                    "player.clients");
            final JsonObject values = byEnumName != null ? byEnumName : byClientName;
            if (values == null) {
                continue;
            }
            final String path = "player.clients." + (byEnumName != null ? client.name()
                    : client.getClientName());
            overrides.put(client, new YoutubeClientProfile.Override(
                    readString(values, "clientVersion", path, VERSION),
                    readString(values, "deviceModel", path, DEVICE_MODEL),
                    readString(values, "osVersion", path, VERSION),
                    readInt(values, "androidSdkVersion", path, 1, MAX_ANDROID_SDK_VERSION),
                    readString(values, "userAgent", path, USER_AGENT),
                    readBoolean(values, "muxedFormats", path)));
        }
        return overrides;
    }

    // Reading values. A value which is not there, or is null, is not set, any other one which is
    // not right is an error.

    @Nullable
    private static JsonObject readObject(@Nonnull final JsonObject parent,
                                         @Nonnull final String key,
                                         @Nonnull final String path) throws ParsingException {
        final Object value = parent.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof JsonObject)) {
            throw new ParsingException(describe(path, key) + " is not an object");
        }
        return (JsonObject) value;
    }

    @Nullable
    private static String readString(@Nonnull final JsonObject parent,
                                     @Nonnull final String key,
                                     @Nonnull final String path,
                                     @Nonnull final Pattern allowed) throws ParsingException {
        final Object value = parent.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String) || !allowed.matcher((String) value).matches()) {
            throw new ParsingException(describe(path, key) + " is not valid");
        }
        return (String) value;
    }

    @Nullable
    private static Integer readInt(@Nonnull final JsonObject parent,
                                   @Nonnull final String key,
                                   @Nonnull final String path,
                                   final int min,
                                   final int max) throws ParsingException {
        final Object value = parent.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            final double asDouble = number.doubleValue();
            // Must be a finite whole number that fits int, then in range. Comparing to intValue()
            // alone truncates large/fractional values before the check.
            if (Double.isFinite(asDouble) && asDouble == Math.floor(asDouble)
                    && asDouble >= Integer.MIN_VALUE && asDouble <= Integer.MAX_VALUE) {
                final int asInt = number.intValue();
                if (asInt >= min && asInt <= max) {
                    return asInt;
                }
            }
        }
        throw new ParsingException(describe(path, key) + " is not valid");
    }

    @Nullable
    private static Boolean readBoolean(@Nonnull final JsonObject parent,
                                       @Nonnull final String key,
                                       @Nonnull final String path) throws ParsingException {
        final Object value = parent.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Boolean)) {
            throw new ParsingException(describe(path, key) + " is not true or false");
        }
        return (Boolean) value;
    }

    @Nonnull
    private static String describe(@Nonnull final String path, @Nonnull final String key) {
        return path.isEmpty() ? key : path + "." + key;
    }

    // What the extractor takes from it

    /**
     * @return the revision of this document
     */
    public int getRevision() {
        return revision;
    }

    @Nonnull
    static YoutubeRemoteConfig current() {
        return CURRENT.get();
    }

    /**
     * @return the clients to use, in order, or empty to use the built-in ones
     */
    @Nonnull
    Optional<List<YoutubePlayerClient>> getChain() {
        return Optional.ofNullable(chain);
    }

    /**
     * @return the clients which take an account to use, in order, or empty to use the built-in
     * ones. A document with an empty list switches them off.
     */
    @Nonnull
    Optional<List<YoutubePlayerClient>> getAccountChain() {
        return Optional.ofNullable(accountChain);
    }

    /**
     * @return what replaces the values of the profile of a client, or empty if nothing does
     */
    @Nonnull
    Optional<YoutubeClientProfile.Override> getOverride(@Nonnull final YoutubePlayerClient client) {
        return Optional.ofNullable(clients.get(client));
    }
}
