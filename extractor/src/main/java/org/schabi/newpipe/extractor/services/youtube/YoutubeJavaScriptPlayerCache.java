package org.schabi.newpipe.extractor.services.youtube;

import static org.schabi.newpipe.extractor.utils.Utils.isNullOrEmpty;

import org.schabi.newpipe.extractor.exceptions.ParsingException;

import javax.annotation.Nonnull;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * The state behind {@link YoutubeJavaScriptPlayerManager}: YouTube's base JavaScript player and
 * the data which is extracted from it.
 *
 * <p>
 * Compared to keeping all of this forever, which is what a plain static cache does:
 * </p>
 * <ul>
 *     <li>the player is fetched again once it is older than a time to live, as YouTube publishes
 *     new ones regularly and the data extracted from an old one eventually stops being accepted.
 *     If the new one cannot be fetched the old one keeps being used and a new attempt is made
 *     later. If the new one is the same as the old one, nothing which was extracted from it is
 *     lost;</li>
 *     <li>all the data extracted from a player belongs to it and is dropped with it, including the
 *     results of the throttling function, which are only valid for the player which produced
 *     them;</li>
 *     <li>a failed extraction is remembered for a limited time only. This avoids running the
 *     failing extraction again for each of the many streaming URLs of a video, but does not
 *     disable the feature until the application is restarted after a transient failure;</li>
 *     <li>the state can be used from several threads.</li>
 * </ul>
 */
final class YoutubeJavaScriptPlayerCache {

    /**
     * Fetches the base JavaScript player.
     */
    @FunctionalInterface
    interface CodeFetcher {
        @Nonnull
        String fetch(@Nonnull String videoId) throws ParsingException;
    }

    /**
     * The throttling parameter deobfuscation function and the name to call it with.
     *
     * @param name the name of the function
     * @param code the JavaScript code which defines it
     */
    record ThrottlingFunction(@Nonnull String name, @Nonnull String code) {
    }

    /**
     * Extracts data from the base JavaScript player and runs the extracted functions.
     */
    interface Processor {
        @Nonnull
        String extractSignatureTimestamp(@Nonnull String playerCode) throws ParsingException;

        @Nonnull
        String extractSignatureFunction(@Nonnull String playerCode) throws ParsingException;

        @Nonnull
        ThrottlingFunction extractThrottlingFunction(@Nonnull String playerCode)
                throws ParsingException;

        /**
         * @return the deobfuscated signature, or {@code null}
         */
        String runSignatureFunction(@Nonnull String function, @Nonnull String obfuscatedSignature);

        /**
         * @return the deobfuscated throttling parameter, or {@code null}
         */
        String runThrottlingFunction(@Nonnull ThrottlingFunction function,
                                     @Nonnull String obfuscatedParameter);
    }

    @FunctionalInterface
    private interface Extraction<T> {
        @Nonnull
        T extract() throws ParsingException;
    }

    /**
     * A value which is extracted on first use, or the failure to extract it, which is remembered
     * for the failure time to live.
     *
     * @param <T> the type of the value
     */
    private static final class Extracted<T> {
        private final String failureMessage;
        private T value;
        private ParsingException failure;
        private long failedAtNanos;

        private Extracted(@Nonnull final String failureMessage) {
            this.failureMessage = failureMessage;
        }

        synchronized T get(@Nonnull final Extraction<T> extraction,
                           final long failureTimeToLiveNanos,
                           @Nonnull final LongSupplier nanoClock) throws ParsingException {
            if (value != null) {
                return value;
            }
            if (failure != null && nanoClock.getAsLong() - failedAtNanos < failureTimeToLiveNanos) {
                throw failure;
            }

            try {
                value = extraction.extract();
                failure = null;
                return value;
            } catch (final ParsingException e) {
                fail(e, nanoClock);
                throw e;
            } catch (final RuntimeException e) {
                fail(new ParsingException(failureMessage, e), nanoClock);
                throw failure;
            }
        }

        private void fail(@Nonnull final ParsingException exception,
                          @Nonnull final LongSupplier nanoClock) {
            failure = exception;
            failedAtNanos = nanoClock.getAsLong();
        }
    }

    /**
     * One version of the base JavaScript player, and everything extracted from it.
     */
    private static final class Player {
        private final String code;
        /** The time from which a newer player should be fetched. Guarded by the cache's lock. */
        private long refreshAtNanos;

        private final Extracted<Integer> signatureTimestamp =
                new Extracted<>("Could not get signature timestamp");
        private final Extracted<String> signatureFunction = new Extracted<>(
                "Could not get signature parameter deobfuscation JavaScript function");
        private final Extracted<ThrottlingFunction> throttlingFunction = new Extracted<>(
                "Could not get throttling parameter deobfuscation JavaScript function");
        private final ConcurrentHashMap<String, String> throttlingParameters =
                new ConcurrentHashMap<>();

        private Player(@Nonnull final String code, final long refreshAtNanos) {
            this.code = code;
            this.refreshAtNanos = refreshAtNanos;
        }
    }

    private final CodeFetcher fetcher;
    private final Processor processor;
    private final long timeToLiveNanos;
    private final long refreshRetryDelayNanos;
    private final long failureTimeToLiveNanos;
    private final LongSupplier nanoClock;

    private final Object lock = new Object();
    /** Guarded by {@link #lock}. */
    private Player player;

    /**
     * @param fetcher            gets the base JavaScript player
     * @param processor          extracts the data from the player and runs the functions
     * @param timeToLive         how long a player is used before a newer one is looked for
     * @param refreshRetryDelay  how long to wait before looking again for a newer player after a
     *                           failure to fetch it, during which the old one is used
     * @param failureTimeToLive  how long a failed extraction is remembered
     * @param nanoClock          the source of the time, in nanoseconds
     */
    YoutubeJavaScriptPlayerCache(@Nonnull final CodeFetcher fetcher,
                                 @Nonnull final Processor processor,
                                 @Nonnull final Duration timeToLive,
                                 @Nonnull final Duration refreshRetryDelay,
                                 @Nonnull final Duration failureTimeToLive,
                                 @Nonnull final LongSupplier nanoClock) {
        this.fetcher = Objects.requireNonNull(fetcher);
        this.processor = Objects.requireNonNull(processor);
        this.timeToLiveNanos = timeToLive.toNanos();
        this.refreshRetryDelayNanos = refreshRetryDelay.toNanos();
        this.failureTimeToLiveNanos = failureTimeToLive.toNanos();
        this.nanoClock = Objects.requireNonNull(nanoClock);
    }

    @Nonnull
    Integer getSignatureTimestamp(@Nonnull final String videoId) throws ParsingException {
        final Player current = getPlayer(videoId);
        return current.signatureTimestamp.get(() -> {
            final String timestamp = processor.extractSignatureTimestamp(current.code);
            try {
                return Integer.valueOf(timestamp);
            } catch (final NumberFormatException e) {
                throw new ParsingException("Could not convert signature timestamp to a number", e);
            }
        }, failureTimeToLiveNanos, nanoClock);
    }

    @Nonnull
    String deobfuscateSignature(@Nonnull final String videoId,
                                @Nonnull final String obfuscatedSignature)
            throws ParsingException {
        final Player current = getPlayer(videoId);
        final String function = current.signatureFunction.get(
                () -> processor.extractSignatureFunction(current.code), failureTimeToLiveNanos,
                nanoClock);

        try {
            // Return an empty parameter in the case the function returns null
            return Objects.requireNonNullElse(
                    processor.runSignatureFunction(function, obfuscatedSignature), "");
        } catch (final Exception e) {
            // This shouldn't happen as the function validity is checked when it is extracted
            throw new ParsingException(
                    "Could not run signature parameter deobfuscation JavaScript function", e);
        }
    }

    @Nonnull
    String getUrlWithThrottlingParameterDeobfuscated(@Nonnull final String videoId,
                                                     @Nonnull final String streamingUrl)
            throws ParsingException {
        final String obfuscatedParameter =
                YoutubeThrottlingParameterUtils.getThrottlingParameterFromStreamingUrl(
                        streamingUrl);
        // If the throttling parameter is not present, return the original streaming URL, which
        // needs no JavaScript player
        if (obfuscatedParameter == null) {
            return streamingUrl;
        }

        final Player current = getPlayer(videoId);

        // The same parameter is common to many streaming URLs of the same player response
        final String cached = current.throttlingParameters.get(obfuscatedParameter);
        if (cached != null) {
            return streamingUrl.replace(obfuscatedParameter, cached);
        }

        final ThrottlingFunction function = current.throttlingFunction.get(
                () -> processor.extractThrottlingFunction(current.code), failureTimeToLiveNanos,
                nanoClock);

        try {
            final String deobfuscated = processor.runThrottlingFunction(function,
                    obfuscatedParameter);
            if (isNullOrEmpty(deobfuscated)) {
                throw new IllegalStateException("Extracted n-parameter is empty");
            }

            current.throttlingParameters.put(obfuscatedParameter, deobfuscated);
            return streamingUrl.replace(obfuscatedParameter, deobfuscated);
        } catch (final Exception e) {
            // This shouldn't happen as the function validity is checked when it is extracted
            throw new ParsingException(
                    "Could not run throttling parameter deobfuscation JavaScript function", e);
        }
    }

    int getThrottlingParametersCacheSize() {
        final Player current;
        synchronized (lock) {
            current = player;
        }
        return current == null ? 0 : current.throttlingParameters.size();
    }

    void clearThrottlingParametersCache() {
        final Player current;
        synchronized (lock) {
            current = player;
        }
        if (current != null) {
            current.throttlingParameters.clear();
        }
    }

    /**
     * Drops the player and everything extracted from it, including remembered failures.
     */
    void clearAll() {
        synchronized (lock) {
            player = null;
        }
    }

    /**
     * Gets the player to use, fetching it if there is none and looking for a newer one if it is
     * too old.
     */
    @Nonnull
    private Player getPlayer(@Nonnull final String videoId) throws ParsingException {
        synchronized (lock) {
            final long now = nanoClock.getAsLong();

            if (player == null) {
                // A failure is thrown, and a later call tries again
                player = new Player(fetcher.fetch(videoId), now + timeToLiveNanos);
                return player;
            }

            // The subtraction keeps working if the clock wraps around, unlike a comparison
            if (player.refreshAtNanos - now > 0) {
                return player;
            }

            final String newCode;
            try {
                newCode = fetcher.fetch(videoId);
            } catch (final ParsingException e) {
                // The old player is better than nothing, so keep it and try again later
                player.refreshAtNanos = now + refreshRetryDelayNanos;
                return player;
            }

            if (newCode.equals(player.code)) {
                // Nothing changed, so what was extracted is still valid
                player.refreshAtNanos = now + timeToLiveNanos;
            } else {
                player = new Player(newCode, now + timeToLiveNanos);
            }
            return player;
        }
    }
}
