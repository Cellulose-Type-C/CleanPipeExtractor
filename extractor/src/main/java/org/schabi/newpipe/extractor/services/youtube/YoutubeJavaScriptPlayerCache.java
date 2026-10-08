package org.schabi.newpipe.extractor.services.youtube;

import org.schabi.newpipe.extractor.exceptions.ParsingException;

import javax.annotation.Nonnull;
import java.time.Duration;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * The state behind {@link YoutubeJavaScriptPlayerManager}: YouTube's base JavaScript player and
 * the signature timestamp which is extracted from it.
 *
 * <p>
 * The challenges of the player are not solved here, see {@link YoutubeChallengeSolver}. Compared
 * to keeping all of this forever, which is what a plain static cache does:
 * </p>
 * <ul>
 *     <li>the player is fetched again once it is older than a time to live, as YouTube publishes
 *     new ones regularly and the data extracted from an old one eventually stops being accepted.
 *     If the new one cannot be fetched the old one keeps being used and a new attempt is made
 *     later. If the new one is the same as the old one, nothing which was extracted from it is
 *     lost;</li>
 *     <li>what is extracted from a player belongs to it and is dropped with it;</li>
 *     <li>a failed extraction is remembered for a limited time only. This avoids running the
 *     failing extraction again for each request, but does not disable the feature until the
 *     application is restarted after a transient failure;</li>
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
     * Extracts data from the base JavaScript player.
     */
    @FunctionalInterface
    interface Processor {
        @Nonnull
        String extractSignatureTimestamp(@Nonnull String playerCode) throws ParsingException;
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
     * @param processor          extracts the data from the player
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
