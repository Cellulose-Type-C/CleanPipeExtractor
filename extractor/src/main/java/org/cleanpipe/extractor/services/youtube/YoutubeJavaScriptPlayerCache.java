package org.cleanpipe.extractor.services.youtube;

import org.cleanpipe.extractor.exceptions.ParsingException;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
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
 *     <li>the player is looked for again once it is older than a time to live, as YouTube
 *     publishes new ones regularly and the data extracted from an old one eventually stops being
 *     accepted. Looking for a newer one fetches only the address of the player YouTube currently
 *     serves, which is small: when it is still the address of the player in use, the file cannot
 *     have changed and nothing which was extracted from it is lost, and the player itself is
 *     downloaded only when YouTube serves a different one. If the address or the new player
 *     cannot be fetched the old one keeps being used and a new attempt is made later;</li>
 *     <li>what is extracted from a player belongs to it and is dropped with it;</li>
 *     <li>a failed extraction is remembered for a limited time only. This avoids running the
 *     failing extraction again for each request, but does not disable the feature until the
 *     application is restarted after a transient failure;</li>
 *     <li>the state can be used from several threads.</li>
 * </ul>
 */
final class YoutubeJavaScriptPlayerCache {

    /**
     * Fetches the base JavaScript player, together with the address it was fetched from.
     */
    @FunctionalInterface
    interface CodeFetcher {
        @Nonnull
        YoutubeJavaScriptExtractor.PlayerFile fetch(@Nonnull String videoId)
                throws ParsingException;
    }

    /**
     * Fetches only the address of the base JavaScript player YouTube currently serves, without
     * downloading the player itself.
     */
    @FunctionalInterface
    interface UrlFetcher {
        @Nonnull
        String fetchUrl(@Nonnull String videoId) throws ParsingException;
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
        /** The address the code was fetched from. A player file does not change while it is up. */
        private final String url;
        private final String code;
        /** The time from which a newer player should be looked for. Guarded by the cache's lock. */
        private long refreshAtNanos;

        private final Extracted<Integer> signatureTimestamp =
                new Extracted<>("Could not get signature timestamp");

        private Player(@Nonnull final String url, @Nonnull final String code,
                       final long refreshAtNanos) {
            this.url = url;
            this.code = code;
            this.refreshAtNanos = refreshAtNanos;
        }
    }

    private final CodeFetcher fetcher;
    private final UrlFetcher urlFetcher;
    private final Processor processor;
    private final long timeToLiveNanos;
    private final long refreshRetryDelayNanos;
    private final long failureTimeToLiveNanos;
    private final LongSupplier nanoClock;

    private final Object lock = new Object();
    /**
     * Serializes refreshes, so concurrent loads do not each download the player at the same
     * time. The network requests of a refresh run outside {@link #lock}, under this mutex
     * instead, and only the resulting state is committed under {@link #lock}.
     */
    private final Object refreshMutex = new Object();
    /** Guarded by {@link #lock}. */
    private Player player;
    /** Incremented by clearAll(); an in-flight fetch from an older generation is discarded. */
    private long generation;

    /**
     * @param fetcher            gets the base JavaScript player, together with its address
     * @param urlFetcher         gets only the address of the base JavaScript player
     * @param processor          extracts the data from the player
     * @param timeToLive         how long a player is used before a newer one is looked for
     * @param refreshRetryDelay  how long to wait before looking again for a newer player after a
     *                           failure to fetch it, during which the old one is used
     * @param failureTimeToLive  how long a failed extraction is remembered
     * @param nanoClock          the source of the time, in nanoseconds
     */
    YoutubeJavaScriptPlayerCache(@Nonnull final CodeFetcher fetcher,
                                 @Nonnull final UrlFetcher urlFetcher,
                                 @Nonnull final Processor processor,
                                 @Nonnull final Duration timeToLive,
                                 @Nonnull final Duration refreshRetryDelay,
                                 @Nonnull final Duration failureTimeToLive,
                                 @Nonnull final LongSupplier nanoClock) {
        this.fetcher = Objects.requireNonNull(fetcher);
        this.urlFetcher = Objects.requireNonNull(urlFetcher);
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
    String getPlayerUrl(@Nonnull final String videoId) throws ParsingException {
        return getPlayer(videoId).url;
    }

    @Nonnull
    String getPlayerCode(@Nonnull final String videoId,
                         @Nonnull final String expectedUrl) throws ParsingException {
        synchronized (lock) {
            if (player != null && expectedUrl.equals(player.url)) {
                return player.code;
            }
        }
        final Player fetched = getPlayer(videoId);
        if (expectedUrl.equals(fetched.url)) {
            return fetched.code;
        }
        return YoutubeJavaScriptExtractor.downloadJavaScriptCode(expectedUrl);
    }

    @Nullable
    String getCurrentPlayerUrl() {
        synchronized (lock) {
            return player != null ? player.url : null;
        }
    }

    /**
     * Drops the player and everything extracted from it, including remembered failures.
     */
    void clearAll() {
        synchronized (lock) {
            player = null;
            generation++;
        }
    }

    /**
     * Gets the player to use, fetching it if there is none and looking for a newer one if it is
     * too old.
     *
     * <p>
     * The network requests of a refresh run outside the state lock: callers which only want the
     * player are otherwise serialized behind a thread downloading a ~1-2 MB file, which turns
     * two concurrent loads into one plus the other. A single refresh mutex keeps the requests
     * from running twice at the same time; whoever waits for it reuses the result of the winner.
     * </p>
     */
    @Nonnull
    private Player getPlayer(@Nonnull final String videoId) throws ParsingException {
        final Player fresh = currentIfFresh();
        if (fresh != null) {
            return fresh;
        }

        synchronized (refreshMutex) {
            // Another thread may have refreshed while this one waited for the mutex
            final Player refreshed = currentIfFresh();
            if (refreshed != null) {
                return refreshed;
            }

            final boolean hasPlayer;
            final String currentUrl;
            final long fetchGeneration;
            synchronized (lock) {
                hasPlayer = player != null;
                currentUrl = player == null ? null : player.url;
                fetchGeneration = generation;
            }

            if (!hasPlayer) {
                // A failure is thrown, and a later call tries again
                final YoutubeJavaScriptExtractor.PlayerFile fetched = fetcher.fetch(videoId);
                synchronized (lock) {
                    if (generation != fetchGeneration) {
                        // clearAll() ran while fetching: do not resurrect the stale player.
                        return current();
                    }
                    player = new Player(fetched.url(), fetched.code(),
                            nanoClock.getAsLong() + timeToLiveNanos);
                    return player;
                }
            }

            // Looking for a newer player needs its address only: a player file does not change
            // while its address stays the same, so the file itself is downloaded only when
            // YouTube serves a different one than the player in use.
            final String url;
            try {
                url = urlFetcher.fetchUrl(videoId);
            } catch (final ParsingException e) {
                // The old player is better than nothing, so keep it and try again later
                postponeRefreshOf(currentUrl, refreshRetryDelayNanos);
                return current();
            }

            if (url.equals(currentUrl)) {
                // Nothing changed, so what was extracted is still valid
                postponeRefreshOf(currentUrl, timeToLiveNanos);
                return current();
            }

            final YoutubeJavaScriptExtractor.PlayerFile fetched;
            try {
                fetched = fetcher.fetch(videoId);
            } catch (final ParsingException e) {
                // The old player is better than nothing, so keep it and try again later
                postponeRefreshOf(currentUrl, refreshRetryDelayNanos);
                return current();
            }

            synchronized (lock) {
                if (generation != fetchGeneration) {
                    // clearAll() ran while fetching: discard the stale result.
                    return current();
                }
                player = new Player(fetched.url(), fetched.code(),
                        nanoClock.getAsLong() + timeToLiveNanos);
                return player;
            }
        }
    }

    @Nullable
    private Player currentIfFresh() {
        synchronized (lock) {
            final long now = nanoClock.getAsLong();
            // The subtraction keeps working if the clock wraps around, unlike a comparison
            if (player != null && player.refreshAtNanos - now > 0) {
                return player;
            }
            return null;
        }
    }

    @Nonnull
    private Player current() {
        synchronized (lock) {
            return Objects.requireNonNull(player, "No player to use");
        }
    }

    /**
     * Moves the next refresh later in time, but only if the player still is the one the caller
     * saw, so a refresh which finished in the meantime is not pushed away.
     */
    private void postponeRefreshOf(@Nullable final String url, final long delayNanos) {
        synchronized (lock) {
            if (player != null && (url == null || player.url.equals(url))) {
                player.refreshAtNanos = nanoClock.getAsLong() + delayNanos;
            }
        }
    }
}
