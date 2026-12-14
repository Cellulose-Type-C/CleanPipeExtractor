package org.cleanpipe.extractor.services.youtube;

import javax.annotation.Nonnull;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Remembers which {@link YoutubePlayerClient}s have recently been failing, so that a client which
 * YouTube stopped serving is not tried first, and does not cost a failed request, for every video
 * until it works again.
 *
 * <p>
 * A client becomes <i>unhealthy</i> after a number of failures in a row, and is then moved to the
 * end of the order for a cool-down time. It is not removed, so that it is still tried if all the
 * others fail too. Once the cool-down is over it is tried in its normal place again, and a single
 * new failure puts it back at the end. Any success makes it healthy at once.
 * </p>
 *
 * <p>
 * This class is thread-safe.
 * </p>
 */
final class YoutubePlayerClientHealth {

    private static final class State {
        private int consecutiveFailures;
        private long unhealthyUntilNanos;
    }

    private final Map<YoutubePlayerClient, State> states = new EnumMap<>(YoutubePlayerClient.class);
    private final int failureThreshold;
    private final long cooldownNanos;
    private final LongSupplier nanoClock;

    /**
     * @param failureThreshold the number of failures in a row after which a client is unhealthy
     * @param cooldown         how long an unhealthy client stays at the end of the order
     * @param nanoClock        the source of the time, in nanoseconds
     */
    YoutubePlayerClientHealth(final int failureThreshold,
                              @Nonnull final Duration cooldown,
                              @Nonnull final LongSupplier nanoClock) {
        if (failureThreshold < 1) {
            throw new IllegalArgumentException("failureThreshold must be at least 1");
        }
        this.failureThreshold = failureThreshold;
        this.cooldownNanos = Objects.requireNonNull(cooldown).toNanos();
        this.nanoClock = Objects.requireNonNull(nanoClock);
    }

    /**
     * Orders clients by health, keeping the given order among the healthy ones and among the
     * unhealthy ones.
     *
     * @param preferred the clients in the order in which they should be tried when all are healthy
     * @return the same clients, with the unhealthy ones at the end
     */
    @Nonnull
    synchronized List<YoutubePlayerClient> order(
            @Nonnull final List<YoutubePlayerClient> preferred) {
        final long now = nanoClock.getAsLong();
        final List<YoutubePlayerClient> healthy = new ArrayList<>(preferred.size());
        final List<YoutubePlayerClient> unhealthy = new ArrayList<>();
        for (final YoutubePlayerClient client : preferred) {
            if (isUnhealthy(client, now)) {
                unhealthy.add(client);
            } else {
                healthy.add(client);
            }
        }
        healthy.addAll(unhealthy);
        return healthy;
    }

    /**
     * Records that a client returned a usable answer: either streams, or a refusal which comes
     * from the video and not from the client.
     */
    synchronized void recordSuccess(@Nonnull final YoutubePlayerClient client) {
        states.remove(client);
    }

    /**
     * Records that a client failed in a way which does not depend on the video.
     */
    synchronized void recordFailure(@Nonnull final YoutubePlayerClient client) {
        final State state = states.computeIfAbsent(client, c -> new State());
        state.consecutiveFailures++;
        if (state.consecutiveFailures >= failureThreshold) {
            // Stays at the threshold after the cool-down, so that one more failure is enough to
            // start a new one
            state.unhealthyUntilNanos = nanoClock.getAsLong() + cooldownNanos;
        }
    }

    /**
     * Immediately moves a client to the end of the order for one cool-down period, e.g. when its
     * player response succeeded but YouTube rejected the resulting media URL with HTTP 403.
     */
    synchronized void markUnhealthy(@Nonnull final YoutubePlayerClient client) {
        final State state = states.computeIfAbsent(client, c -> new State());
        state.consecutiveFailures = Math.max(state.consecutiveFailures + 1, failureThreshold);
        state.unhealthyUntilNanos = nanoClock.getAsLong() + cooldownNanos;
    }

    /**
     * Forgets everything which was recorded.
     */
    synchronized void clear() {
        states.clear();
    }

    private boolean isUnhealthy(@Nonnull final YoutubePlayerClient client, final long now) {
        final State state = states.get(client);
        // The subtraction keeps working if the clock wraps around, unlike a comparison
        return state != null
                && state.consecutiveFailures >= failureThreshold
                && state.unhealthyUntilNanos - now > 0;
    }
}
