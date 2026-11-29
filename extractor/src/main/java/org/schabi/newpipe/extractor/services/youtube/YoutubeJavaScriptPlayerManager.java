package org.schabi.newpipe.extractor.services.youtube;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.utils.Parser;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Manage the extraction and the usage of YouTube's player JavaScript needed data in the YouTube
 * service. It can be used from several threads.
 *
 * <p>
 * YouTube restrict streaming their media in multiple ways by requiring their HTML5 clients to use
 * a signature timestamp, and on streaming URLs a signature deobfuscation function for some
 * contents and a throttling parameter deobfuscation one for all contents.
 * </p>
 *
 * <p>
 * This class provides access to methods which allows to get base JavaScript player's signature
 * timestamp and to deobfuscate streaming URLs' signature and/or throttling parameter of HTML5
 * clients.
 * </p>
 */
public final class YoutubeJavaScriptPlayerManager {

    /**
     * How long the base JavaScript player is used before a newer one is looked for.
     */
    private static final Duration PLAYER_TIME_TO_LIVE = Duration.ofHours(6);
    /**
     * How long to wait before looking again for a newer player, after failing to fetch it.
     */
    private static final Duration PLAYER_REFRESH_RETRY_DELAY = Duration.ofMinutes(5);
    /**
     * How long a failure to extract something from the player is remembered.
     */
    private static final Duration EXTRACTION_FAILURE_TIME_TO_LIVE = Duration.ofMinutes(5);

    private static final YoutubeJavaScriptPlayerCache CACHE = new YoutubeJavaScriptPlayerCache(
            YoutubeJavaScriptExtractor::extractJavaScriptPlayer,
            YoutubeJavaScriptExtractor::extractJavaScriptPlayerUrl,
            YoutubeSignatureUtils::getSignatureTimestamp,
            PLAYER_TIME_TO_LIVE,
            PLAYER_REFRESH_RETRY_DELAY,
            EXTRACTION_FAILURE_TIME_TO_LIVE,
            System::nanoTime);

    /**
     * Solves the challenges with a program which runs in the {@link YoutubeJavaScriptRuntime} of
     * the application. Without one they can not be solved, as the current players need a modern
     * JavaScript engine.
     */
    private static final YoutubeChallengeSolver SOLVER = new YoutubeChallengeSolver(
            new PlayerSource(), System::nanoTime);

    private static final Pattern PLAYER_ID_PATTERN = Pattern.compile("/s/player/([A-Za-z0-9]+)/");

    private YoutubeJavaScriptPlayerManager() {
    }

    private static final class PlayerSource implements YoutubeChallengeSolver.PlayerSource {
        @Nonnull
        @Override
        public YoutubeChallengeSolver.Player findCurrent(@Nonnull final String videoId)
                throws ParsingException {
            // Reuse CACHE's single /iframe_api lookup so signatureTimestamp and n/sig challenges
            // always use the exact same A/B player version.
            final String url = CACHE.getPlayerUrl(videoId);
            try {
                return new YoutubeChallengeSolver.Player(
                        Parser.matchGroup1(PLAYER_ID_PATTERN, url), url);
            } catch (final Parser.RegexException e) {
                throw new ParsingException("The JavaScript player has no version in its address",
                        e);
            }
        }

        @Nonnull
        @Override
        public String download(@Nonnull final YoutubeChallengeSolver.Player player)
                throws ParsingException {
            return CACHE.getPlayerCode("", player.url());
        }
    }

    /**
     * Get the signature timestamp of the base JavaScript player file.
     *
     * <p>
     * A valid signature timestamp sent in the payload of player InnerTube requests is required to
     * get valid stream URLs on HTML5 clients for videos which have obfuscated signatures.
     * </p>
     *
     * <p>
     * The base JavaScript player file will fetched if it is not already done.
     * </p>
     *
     * <p>
     * The result of the extraction is cached, making subsequent calls faster. The player is
     * fetched again after a few hours, and a failed extraction is only remembered for a few
     * minutes, see {@link YoutubeJavaScriptPlayerCache}. {@link #clearAllCaches()} drops
     * everything at once.
     * </p>
     *
     * @param videoId the video ID used to get the JavaScript base player file (an empty one can be
     *                passed, even it is not recommend in order to spoof better official YouTube
     *                clients)
     * @return the signature timestamp of the base JavaScript player file
     * @throws ParsingException if the extraction of the base JavaScript player file or the
     * signature timestamp failed
     */
    @Nonnull
    public static Integer getSignatureTimestamp(@Nonnull final String videoId)
            throws ParsingException {
        final Integer sts = CACHE.getSignatureTimestamp(videoId);
        final String currentUrl = CACHE.getCurrentPlayerUrl();
        if (currentUrl != null) {
            SOLVER.ensurePlayerUrl(currentUrl);
        }
        return sts;
    }

    /**
     * Deobfuscate a signature of a streaming URL using its corresponding JavaScript base player's
     * function.
     *
     * <p>
     * Obfuscated signatures are only present on streaming URLs of some videos with HTML5 clients.
     * </p>
     *
     * @param videoId             the video ID used to get the JavaScript base player file (an
     *                            empty one can be passed, even it is not recommend in order to
     *                            spoof better official YouTube clients)
     * @param obfuscatedSignature the obfuscated signature of a streaming URL
     * @return the deobfuscated signature
     * @throws ParsingException if there is no {@link YoutubeJavaScriptRuntime}, or the
     * signature could not be deobfuscated
     */
    @Nonnull
    public static String deobfuscateSignature(@Nonnull final String videoId,
                                              @Nonnull final String obfuscatedSignature)
            throws ParsingException {
        requireRuntime();
        try {
            return SOLVER.solveSignature(videoId, obfuscatedSignature);
        } catch (final IOException | ExtractionException e) {
            throw asParsingException("Could not deobfuscate the signature", e);
        }
    }

    /**
     * Return a streaming URL with the throttling parameter of a given one deobfuscated, if it is
     * present, using its corresponding JavaScript base player's function.
     *
     * <p>
     * The throttling parameter is present on all streaming URLs of HTML5 clients.
     * </p>
     *
     * <p>
     * If it is not given or deobfuscated, speeds will be throttled to a very slow speed (around 50
     * KB/s) and some streaming URLs could even lead to invalid HTTP responses such a 403 one.
     * </p>
     *
     * <p>
     * As throttling parameters can be common between multiple streaming URLs of the same player
     * response, the solver keeps the answers for the player which produced them, and drops them
     * when a newer player replaces it.
     * </p>
     *
     * @param videoId      the video ID used to get the JavaScript base player file (an empty one
     *                     can be passed, even it is not recommend in order to spoof better
     *                     official YouTube clients)
     * @param streamingUrl a streaming URL
     * @return the original streaming URL if it has no throttling parameter or a URL with a
     * deobfuscated throttling parameter
     * @throws ParsingException if the URL has a throttling parameter and there is no
     * {@link YoutubeJavaScriptRuntime}, or the parameter could not be deobfuscated
     */
    @Nonnull
    public static String getUrlWithThrottlingParameterDeobfuscated(
            @Nonnull final String videoId,
            @Nonnull final String streamingUrl) throws ParsingException {
        final String obfuscated = YoutubeThrottlingParameterUtils
                .getThrottlingParameterFromStreamingUrl(streamingUrl);
        // Without the parameter the URL needs no JavaScript player
        if (obfuscated == null) {
            return streamingUrl;
        }
        requireRuntime();
        try {
            return YoutubeThrottlingParameterUtils.replaceThrottlingParameter(
                    streamingUrl, SOLVER.solveN(videoId, obfuscated));
        } catch (final IOException | ExtractionException e) {
            throw asParsingException("Could not deobfuscate the throttling parameter", e);
        }
    }

    /**
     * Sets the runtime which the challenges of the player are solved with. Without it they can
     * not be solved for the current players, see {@link YoutubeJavaScriptRuntime}.
     *
     * @param runtime the runtime, or {@code null} to remove it
     */
    public static void setJavaScriptRuntime(@Nullable final YoutubeJavaScriptRuntime runtime) {
        SOLVER.setRuntime(runtime);
    }

    /**
     * Sets where what is made from the players is kept, which is in memory by default.
     *
     * @param store the store, or {@code null} for the one in memory
     */
    public static void setPreprocessedPlayerStore(
            @Nullable final YoutubePreprocessedPlayerStore store) {
        SOLVER.setStore(store);
    }

    /**
     * @return whether there is a {@link YoutubeJavaScriptRuntime} to solve the challenges with
     */
    public static boolean isChallengeSolverAvailable() {
        return SOLVER.isAvailable();
    }

    /**
     * Prepares the current player, which takes a long time the first time for a version of it,
     * so that the first stream which needs it does not have to wait. It is meant to be called
     * from a background thread.
     *
     * @throws ParsingException if there is no runtime, or the player could not be prepared
     */
    public static void prepareCurrentPlayer() throws ParsingException {
        try {
            SOLVER.prepare("", List.of("0123456789abcdefghij"), List.of());
        } catch (final IOException | ExtractionException e) {
            throw asParsingException("Could not prepare the JavaScript player", e);
        }
    }

    /**
     * Solves all the challenges of the streams of a player response at once, which is much faster
     * than solving them when each stream is built. What is not solved here is solved then.
     *
     * @param videoId       the video, to find the player with
     * @param streamingData the {@code streamingData} of a player response
     * @throws ParsingException if there is no runtime, or the challenges could not be solved
     */
    public static void prepareStreamingData(@Nonnull final String videoId,
                                            @Nonnull final JsonObject streamingData)
            throws ParsingException {
        final Set<String> nChallenges = new LinkedHashSet<>();
        final Set<Integer> signatureLengths = new LinkedHashSet<>();

        for (final String key : new String[]{"formats", "adaptiveFormats"}) {
            final JsonArray formats = streamingData.getArray(key);
            if (formats == null) {
                continue;
            }
            for (int i = 0; i < formats.size(); i++) {
                final JsonObject format = formats.getObject(i);
                if (format == null) {
                    continue;
                }
                String url = format.getString("url");
                if (url == null) {
                    final String cipher = format.getString("signatureCipher",
                            format.getString("cipher"));
                    if (cipher == null) {
                        continue;
                    }
                    final Map<String, String> parameters = Parser.compatParseMap(cipher);
                    url = parameters.get("url");
                    final String signature = parameters.get("s");
                    if (signature != null) {
                        signatureLengths.add(signature.length());
                    }
                }
                if (url != null) {
                    final String n = YoutubeThrottlingParameterUtils
                            .getThrottlingParameterFromStreamingUrl(url);
                    if (n != null) {
                        nChallenges.add(n);
                    }
                }
            }
        }

        if (nChallenges.isEmpty() && signatureLengths.isEmpty()) {
            return;
        }
        try {
            SOLVER.prepare(videoId, nChallenges, signatureLengths);
        } catch (final IOException | ExtractionException e) {
            throw asParsingException("Could not solve the challenges of the streams", e);
        }
    }

    private static void requireRuntime() throws ParsingException {
        if (!SOLVER.isAvailable()) {
            throw new ParsingException("The challenges of the JavaScript player can not be "
                    + "solved without a JavaScript runtime, see setJavaScriptRuntime");
        }
    }

    @Nonnull
    private static ParsingException asParsingException(@Nonnull final String message,
                                                       @Nonnull final Exception cause) {
        return cause instanceof ParsingException ? (ParsingException) cause
                : new ParsingException(message, cause);
    }

    /**
     * Clear all caches.
     *
     * <p>
     * This method will clear all cached JavaScript code, everything extracted from it and the
     * remembered extraction failures.
     * </p>
     *
     * <p>
     * The next time {@link #getSignatureTimestamp(String)},
     * {@link #deobfuscateSignature(String, String)} or
     * {@link #getUrlWithThrottlingParameterDeobfuscated(String, String)} is called, the JavaScript
     * code will be fetched again and the corresponding extraction methods will be ran.
     * </p>
     */
    public static void clearAllCaches() {
        CACHE.clearAll();
        SOLVER.clear();
    }
}
