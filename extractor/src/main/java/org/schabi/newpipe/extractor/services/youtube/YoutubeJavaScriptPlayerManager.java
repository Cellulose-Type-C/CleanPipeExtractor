package org.schabi.newpipe.extractor.services.youtube;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.utils.JavaScript;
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
            YoutubeJavaScriptExtractor::extractJavaScriptPlayerCode,
            new DefaultProcessor(),
            PLAYER_TIME_TO_LIVE,
            PLAYER_REFRESH_RETRY_DELAY,
            EXTRACTION_FAILURE_TIME_TO_LIVE,
            System::nanoTime);

    /**
     * Solves the challenges with a program which runs in the {@link YoutubeJavaScriptRuntime} of
     * the application, if it has set one, which is what works with the current players. Without
     * one, the functions are found with regular expressions and run with Rhino, which only works
     * with some players.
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
            final String url = YoutubeJavaScriptExtractor.extractJavaScriptPlayerUrl(videoId);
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
            return YoutubeJavaScriptExtractor.downloadJavaScriptCode(player.url());
        }
    }

    /**
     * Extracts the data from the real player code with the YouTube utilities.
     */
    private static final class DefaultProcessor implements YoutubeJavaScriptPlayerCache.Processor {
        @Nonnull
        @Override
        public String extractSignatureTimestamp(@Nonnull final String playerCode)
                throws ParsingException {
            return YoutubeSignatureUtils.getSignatureTimestamp(playerCode);
        }

        @Nonnull
        @Override
        public String extractSignatureFunction(@Nonnull final String playerCode)
                throws ParsingException {
            return YoutubeSignatureUtils.getDeobfuscationCode(playerCode);
        }

        @Nonnull
        @Override
        public YoutubeJavaScriptPlayerCache.ThrottlingFunction extractThrottlingFunction(
                @Nonnull final String playerCode) throws ParsingException {
            final String name =
                    YoutubeThrottlingParameterUtils.getDeobfuscationFunctionName(playerCode);
            return new YoutubeJavaScriptPlayerCache.ThrottlingFunction(name,
                    YoutubeThrottlingParameterUtils.getDeobfuscationFunction(playerCode, name));
        }

        @Override
        public String runSignatureFunction(@Nonnull final String function,
                                           @Nonnull final String obfuscatedSignature) {
            return JavaScript.run(function, YoutubeSignatureUtils.DEOBFUSCATION_FUNCTION_NAME,
                    obfuscatedSignature);
        }

        @Override
        public String runThrottlingFunction(
                @Nonnull final YoutubeJavaScriptPlayerCache.ThrottlingFunction function,
                @Nonnull final String obfuscatedParameter) {
            return JavaScript.run(function.code(), function.name(), obfuscatedParameter);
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
        return CACHE.getSignatureTimestamp(videoId);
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
     * @throws ParsingException if the extraction of the base JavaScript player file or the
     * signature deobfuscation function failed
     */
    @Nonnull
    public static String deobfuscateSignature(@Nonnull final String videoId,
                                              @Nonnull final String obfuscatedSignature)
            throws ParsingException {
        if (SOLVER.isAvailable()) {
            try {
                return SOLVER.solveSignature(videoId, obfuscatedSignature);
            } catch (final IOException | ExtractionException e) {
                throw asParsingException("Could not deobfuscate the signature", e);
            }
        }
        return CACHE.deobfuscateSignature(videoId, obfuscatedSignature);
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
     * response, deobfuscated parameters are cached with their obfuscated variant, in order to
     * improve performance with multiple calls of this method having the same obfuscated throttling
     * parameter. They are only valid for the player which produced them, so they are dropped when
     * a newer player replaces it.
     * </p>
     *
     * <p>
     * The cache's size can be get using {@link #getThrottlingParametersCacheSize()} and the cache
     * can be cleared using {@link #clearThrottlingParametersCache()} or {@link #clearAllCaches()}.
     * </p>
     *
     * @param videoId      the video ID used to get the JavaScript base player file (an empty one
     *                     can be passed, even it is not recommend in order to spoof better
     *                     official YouTube clients)
     * @param streamingUrl a streaming URL
     * @return the original streaming URL if it has no throttling parameter or a URL with a
     * deobfuscated throttling parameter
     * @throws ParsingException if the extraction of the base JavaScript player file or the
     * throttling parameter deobfuscation function failed
     */
    @Nonnull
    public static String getUrlWithThrottlingParameterDeobfuscated(
            @Nonnull final String videoId,
            @Nonnull final String streamingUrl) throws ParsingException {
        if (SOLVER.isAvailable()) {
            final String obfuscated = YoutubeThrottlingParameterUtils
                    .getThrottlingParameterFromStreamingUrl(streamingUrl);
            if (obfuscated == null) {
                return streamingUrl;
            }
            try {
                return streamingUrl.replace(obfuscated, SOLVER.solveN(videoId, obfuscated));
            } catch (final IOException | ExtractionException e) {
                throw asParsingException("Could not deobfuscate the throttling parameter", e);
            }
        }
        return CACHE.getUrlWithThrottlingParameterDeobfuscated(videoId, streamingUrl);
    }

    /**
     * Sets the runtime which the challenges of the player are solved with. Without it they can
     * not be solved for the current players, see {@link YoutubeJavaScriptRuntime}.
     *
     * @param runtime the runtime, or {@code null} to go back to the regular expressions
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
            for (int i = 0; i < formats.size(); i++) {
                final JsonObject format = formats.getObject(i);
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

    @Nonnull
    private static ParsingException asParsingException(@Nonnull final String message,
                                                       @Nonnull final Exception cause) {
        return cause instanceof ParsingException ? (ParsingException) cause
                : new ParsingException(message, cause);
    }

    /**
     * Get the current cache size of throttling parameters.
     *
     * @return the current cache size of throttling parameters
     */
    public static int getThrottlingParametersCacheSize() {
        return CACHE.getThrottlingParametersCacheSize();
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

    /**
     * Clear all cached throttling parameters.
     *
     * <p>
     * The throttling parameter deobfuscation function will be ran again on these parameters if
     * streaming URLs containing them are passed in the future.
     * </p>
     *
     * <p>
     * This method doesn't clear the cached throttling parameter deobfuscation function, this can
     * be done using {@link #clearAllCaches()}.
     * </p>
     */
    public static void clearThrottlingParametersCache() {
        CACHE.clearThrottlingParametersCache();
    }
}
