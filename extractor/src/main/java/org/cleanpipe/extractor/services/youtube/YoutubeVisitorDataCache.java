package org.cleanpipe.extractor.services.youtube;

import org.cleanpipe.extractor.exceptions.ExtractionException;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * A thread-safe cache of the {@code visitorData} values returned by YouTube's InnerTube
 * {@code visitor_id} endpoint.
 *
 * <p>
 * Requesting a new {@code visitorData} for every video costs one network round trip before each
 * {@code player} request. A logged-out browser session keeps the same visitor identity for a long
 * time, so reusing the value is both faster and closer to what the official website does.
 * </p>
 *
 * <p>
 * Values are cached per key, so that callers can keep different clients and localizations apart,
 * and expire after a time to live. A failed fetch is never cached: the next call simply tries
 * again. A value which was rejected by YouTube should be dropped with
 * {@link #invalidate(String, String)}.
 * </p>
 */
final class YoutubeVisitorDataCache {

    /**
     * Fetches a new {@code visitorData} value from YouTube.
     */
    @FunctionalInterface
    interface Fetcher {
        @Nonnull
        String fetch() throws IOException, ExtractionException;
    }

    /**
     * A {@code visitorData} value, and whether it was fetched by the call which returned it.
     *
     * <p>
     * A rejected value which was just fetched is not worth retrying with a new one, unlike a
     * cached one which may have expired on YouTube's side.
     * </p>
     *
     * @param value the {@code visitorData}
     * @param fresh {@code true} if the value was fetched by the call, {@code false} if it came
     *              from the cache
     */
    record Lookup(@Nonnull String value, boolean fresh) {
    }

    /**
     * The value of one key. Its monitor is held while it is being fetched, so that concurrent
     * callers for the same key wait for a single request instead of sending one each, while
     * callers for other keys are not blocked.
     */
    private static final class Slot {
        private String value;
        private long fetchedAtNanos;
    }

    private final ConcurrentHashMap<String, Slot> slots = new ConcurrentHashMap<>();
    private final long timeToLiveNanos;
    private final LongSupplier nanoClock;

    YoutubeVisitorDataCache(@Nonnull final Duration timeToLive,
                            @Nonnull final LongSupplier nanoClock) {
        this.timeToLiveNanos = Objects.requireNonNull(timeToLive).toNanos();
        this.nanoClock = Objects.requireNonNull(nanoClock);
    }

    /**
     * Returns the cached value of {@code key}, or fetches and caches a new one if there is none or
     * it is older than the time to live.
     *
     * @param key     what the value belongs to, e.g. the client and the localization
     * @param fetcher gets a new value from YouTube when needed
     * @return the {@code visitorData}, and whether it was just fetched
     */
    @Nonnull
    Lookup get(@Nonnull final String key, @Nonnull final Fetcher fetcher)
            throws IOException, ExtractionException {
        final Slot slot = slots.computeIfAbsent(key, k -> new Slot());
        synchronized (slot) {
            final long now = nanoClock.getAsLong();
            final boolean hasValue = slot.value != null;
            if (hasValue && now - slot.fetchedAtNanos < timeToLiveNanos) {
                return new Lookup(slot.value, false);
            }

            try {
                final String fetched = Objects.requireNonNull(fetcher.fetch());
                slot.value = fetched;
                // Measure age from the end of the request, so a slow one does not shorten it
                slot.fetchedAtNanos = nanoClock.getAsLong();
                return new Lookup(fetched, true);
            } catch (final IOException | ExtractionException e) {
                if (hasValue) {
                    // An expired-but-previously-valid identity is better than failing playback for
                    // a transient /visitor_id error. Keep it (stale, not fresh); a rejected value
                    // is still dropped by invalidate(), so it cannot persist past a real refusal.
                    return new Lookup(slot.value, false);
                }
                throw e;
            }
        }
    }

    /**
     * Drops the value of {@code key} if it is still {@code rejectedValue}.
     *
     * <p>
     * The value is compared so that a caller whose request failed after another one already got a
     * fresh value does not throw that fresh value away.
     * </p>
     *
     * @param key           the key passed to {@link #get(String, Fetcher)}
     * @param rejectedValue the value which should not be used any more
     */
    void invalidate(@Nonnull final String key, @Nonnull final String rejectedValue) {
        final Slot slot = slots.get(key);
        if (slot == null) {
            return;
        }
        synchronized (slot) {
            if (rejectedValue.equals(slot.value)) {
                slot.value = null;
            }
        }
    }

    /**
     * Drops all cached values.
     */
    void clear() {
        slots.clear();
    }
}
