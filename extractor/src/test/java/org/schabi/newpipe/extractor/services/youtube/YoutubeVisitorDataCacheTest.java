package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.exceptions.ParsingException;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

class YoutubeVisitorDataCacheTest {

    private static final Duration TTL = Duration.ofMinutes(10);

    private AtomicLong nanos;
    private AtomicInteger fetchCount;
    private YoutubeVisitorDataCache cache;

    @BeforeEach
    void setUp() {
        nanos = new AtomicLong();
        fetchCount = new AtomicInteger();
        cache = new YoutubeVisitorDataCache(TTL, nanos::get);
    }

    private static void pause(final long millis) throws IOException {
        try {
            Thread.sleep(millis);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted");
        }
    }

    private static void awaitOrFail(final CountDownLatch latch) throws IOException {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IOException("Not released in time");
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted");
        }
    }

    private YoutubeVisitorDataCache.Fetcher counting() {
        return () -> "visitor-" + fetchCount.incrementAndGet();
    }

    @Test
    void secondCallUsesTheCachedValue() throws Exception {
        final var first = cache.get("web", counting());
        final var second = cache.get("web", counting());

        assertEquals("visitor-1", first.value());
        assertTrue(first.fresh());
        assertEquals("visitor-1", second.value());
        assertFalse(second.fresh());
        assertEquals(1, fetchCount.get());
    }

    @Test
    void valueIsFetchedAgainOnceTheTimeToLiveHasPassed() throws Exception {
        cache.get("web", counting());

        nanos.addAndGet(TTL.toNanos() - 1);
        assertFalse(cache.get("web", counting()).fresh());

        nanos.addAndGet(1);
        final var expired = cache.get("web", counting());
        assertTrue(expired.fresh());
        assertEquals("visitor-2", expired.value());
    }

    @Test
    void keysAreIndependent() throws Exception {
        assertEquals("visitor-1", cache.get("web|en-GB|GB", counting()).value());
        assertEquals("visitor-2", cache.get("visionos|en-GB|GB", counting()).value());
        assertEquals("visitor-1", cache.get("web|en-GB|GB", counting()).value());
        assertEquals(2, fetchCount.get());
    }

    @Test
    void failedFetchIsNotCached() throws Exception {
        assertThrows(IOException.class, () -> cache.get("web", () -> {
            throw new IOException("offline");
        }));
        assertThrows(ParsingException.class, () -> cache.get("web", () -> {
            throw new ParsingException("no visitorData");
        }));

        final var recovered = cache.get("web", counting());
        assertEquals("visitor-1", recovered.value());
        assertTrue(recovered.fresh());
    }

    @Test
    void invalidateDropsTheRejectedValue() throws Exception {
        cache.get("web", counting());

        cache.invalidate("web", "visitor-1");

        final var replaced = cache.get("web", counting());
        assertEquals("visitor-2", replaced.value());
        assertTrue(replaced.fresh());
    }

    @Test
    void invalidateKeepsAValueWhichWasAlreadyReplaced() throws Exception {
        cache.get("web", counting());
        cache.invalidate("web", "visitor-1");
        cache.get("web", counting());

        // A slower caller reports the old value as rejected after it has been replaced
        cache.invalidate("web", "visitor-1");

        final var current = cache.get("web", counting());
        assertEquals("visitor-2", current.value());
        assertFalse(current.fresh());
        assertEquals(2, fetchCount.get());
    }

    @Test
    void invalidateOfAnUnknownKeyDoesNothing() {
        cache.invalidate("unknown", "visitor-1");
    }

    @Test
    void clearDropsEverything() throws Exception {
        cache.get("web", counting());
        cache.get("visionos", counting());

        cache.clear();

        assertTrue(cache.get("web", counting()).fresh());
        assertTrue(cache.get("visionos", counting()).fresh());
        assertEquals(4, fetchCount.get());
    }

    @Test
    void concurrentCallsForTheSameKeyShareOneRequest() throws Exception {
        final int callers = 8;
        final ExecutorService executor = Executors.newFixedThreadPool(callers);
        try {
            final CountDownLatch start = new CountDownLatch(1);
            final List<Future<YoutubeVisitorDataCache.Lookup>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    return cache.get("web", () -> {
                        // Long enough for the other callers to be waiting for this request
                        pause(100);
                        return "visitor-" + fetchCount.incrementAndGet();
                    });
                }));
            }
            start.countDown();

            int fresh = 0;
            for (final var result : results) {
                final var lookup = result.get(10, TimeUnit.SECONDS);
                assertEquals("visitor-1", lookup.value());
                if (lookup.fresh()) {
                    fresh++;
                }
            }
            assertEquals(1, fetchCount.get());
            assertEquals(1, fresh);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void aSlowFetchOfOneKeyDoesNotBlockOtherKeys() throws Exception {
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            final CountDownLatch slowFetchStarted = new CountDownLatch(1);
            final CountDownLatch releaseSlowFetch = new CountDownLatch(1);
            final Future<?> slow = executor.submit(() -> cache.get("slow", () -> {
                slowFetchStarted.countDown();
                awaitOrFail(releaseSlowFetch);
                return "slow-value";
            }));
            assertTrue(slowFetchStarted.await(10, TimeUnit.SECONDS));

            // Would deadlock the test if the keys shared a lock
            assertEquals("visitor-1", cache.get("other", counting()).value());

            releaseSlowFetch.countDown();
            slow.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }
}
