package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.exceptions.ParsingException;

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

class YoutubeJavaScriptPlayerCacheTest {

    private static final Duration TTL = Duration.ofHours(6);
    private static final Duration RETRY_DELAY = Duration.ofMinutes(5);
    private static final Duration FAILURE_TTL = Duration.ofMinutes(5);

    private AtomicLong nanos;
    private FakePlayer fake;
    private YoutubeJavaScriptPlayerCache cache;

    /** Plays the roles of YouTube's player, of its address and of the code which extracts from it. */
    private static final class FakePlayer
            implements YoutubeJavaScriptPlayerCache.CodeFetcher,
            YoutubeJavaScriptPlayerCache.UrlFetcher,
            YoutubeJavaScriptPlayerCache.Processor {
        String url = "https://www.youtube.com/s/player/hash1/base.js";
        String code = "player-v1";
        ParsingException urlFetchFailure;
        ParsingException fetchFailure;
        ParsingException timestampFailure;
        RuntimeException timestampRuntimeFailure;
        /** The timestamp of the player with this code, or the default if there is none. */
        String timestamp = "20000";
        final AtomicInteger urlLookups = new AtomicInteger();
        final AtomicInteger fetches = new AtomicInteger();
        final AtomicInteger timestampExtractions = new AtomicInteger();
        final List<String> fetchedFor = new ArrayList<>();
        final List<String> extractedFrom = new ArrayList<>();

        @Override
        public synchronized String fetchUrl(final String videoId) throws ParsingException {
            urlLookups.incrementAndGet();
            if (urlFetchFailure != null) {
                throw urlFetchFailure;
            }
            return url;
        }

        @Override
        public synchronized YoutubeJavaScriptExtractor.PlayerFile fetch(final String videoId)
                throws ParsingException {
            fetches.incrementAndGet();
            fetchedFor.add(videoId);
            if (fetchFailure != null) {
                throw fetchFailure;
            }
            return new YoutubeJavaScriptExtractor.PlayerFile(url, code);
        }

        @Override
        public String extractSignatureTimestamp(final String playerCode) throws ParsingException {
            timestampExtractions.incrementAndGet();
            extractedFrom.add(playerCode);
            if (timestampFailure != null) {
                throw timestampFailure;
            }
            if (timestampRuntimeFailure != null) {
                throw timestampRuntimeFailure;
            }
            return timestamp;
        }
    }

    @BeforeEach
    void setUp() {
        nanos = new AtomicLong();
        fake = new FakePlayer();
        cache = new YoutubeJavaScriptPlayerCache(fake, fake, fake, TTL, RETRY_DELAY, FAILURE_TTL,
                nanos::get);
    }

    private void advance(final Duration duration) {
        nanos.addAndGet(duration.toNanos());
    }

    // Fetching and refreshing the player

    @Test
    void playerIsFetchedOnceForAllTheCalls() throws Exception {
        cache.getSignatureTimestamp("video1");
        cache.getSignatureTimestamp("video2");
        cache.getSignatureTimestamp("video3");

        assertEquals(1, fake.fetches.get());
        assertEquals(List.of("video1"), fake.fetchedFor);
    }

    @Test
    void failedFirstFetchIsNotRemembered() throws Exception {
        fake.fetchFailure = new ParsingException("offline");
        assertSame(fake.fetchFailure, assertThrows(ParsingException.class,
                () -> cache.getSignatureTimestamp("video")));

        fake.fetchFailure = null;

        assertEquals(20000, cache.getSignatureTimestamp("video"));
        assertEquals(2, fake.fetches.get());
    }

    @Test
    void playerIsLookedForAgainAfterTheTimeToLive() throws Exception {
        cache.getSignatureTimestamp("video");

        advance(TTL.minusNanos(1));
        cache.getSignatureTimestamp("video");
        assertEquals(0, fake.urlLookups.get());

        advance(Duration.ofNanos(1));
        cache.getSignatureTimestamp("video");
        // Only the address is looked for, which is enough to know the player did not change
        assertEquals(1, fake.urlLookups.get());
        assertEquals(1, fake.fetches.get());
    }

    @Test
    void unchangedPlayerKeepsWhatWasExtractedFromIt() throws Exception {
        cache.getSignatureTimestamp("video");

        advance(TTL);
        cache.getSignatureTimestamp("video");

        // The address is still the same, so the player itself is not downloaded again
        assertEquals(1, fake.fetches.get());
        assertEquals(1, fake.timestampExtractions.get());
    }

    @Test
    void aChangedAddressDownloadsTheNewPlayer() throws Exception {
        assertEquals(20000, cache.getSignatureTimestamp("video"));

        advance(TTL);
        fake.url = "https://www.youtube.com/s/player/hash2/base.js";
        fake.code = "player-v2";
        fake.timestamp = "20001";

        // The timestamp of the old player must not be used with the new one
        assertEquals(20001, cache.getSignatureTimestamp("video"));
        assertEquals(2, fake.fetches.get());
        assertEquals(List.of("player-v1", "player-v2"), fake.extractedFrom);
    }

    @Test
    void oldPlayerKeepsBeingUsedWhenTheNewAddressCannotBeFound() throws Exception {
        cache.getSignatureTimestamp("video");
        advance(TTL);
        fake.urlFetchFailure = new ParsingException("offline");

        // No exception, and nothing is extracted again
        assertEquals(20000, cache.getSignatureTimestamp("video"));
        assertEquals(1, fake.fetches.get());
        assertEquals(1, fake.timestampExtractions.get());

        // Not tried again for each call
        cache.getSignatureTimestamp("video");
        advance(RETRY_DELAY.minusNanos(1));
        cache.getSignatureTimestamp("video");
        assertEquals(1, fake.urlLookups.get());

        // Tried again later, and the new player is used once it can be found
        fake.urlFetchFailure = null;
        fake.url = "https://www.youtube.com/s/player/hash2/base.js";
        fake.code = "player-v2";
        fake.timestamp = "20001";
        advance(Duration.ofNanos(1));
        assertEquals(20001, cache.getSignatureTimestamp("video"));
        assertEquals(2, fake.fetches.get());
    }

    @Test
    void oldPlayerKeepsBeingUsedWhenTheNewOneCannotBeFetched() throws Exception {
        cache.getSignatureTimestamp("video");
        advance(TTL);
        fake.url = "https://www.youtube.com/s/player/hash2/base.js";
        fake.fetchFailure = new ParsingException("offline");

        // No exception, and nothing is extracted again. The fetch counter counts the failed
        // download attempt too (the URL lookup does not download).
        assertEquals(20000, cache.getSignatureTimestamp("video"));
        assertEquals(2, fake.fetches.get());
        assertEquals(1, fake.timestampExtractions.get());

        // Not tried again for each call
        cache.getSignatureTimestamp("video");
        advance(RETRY_DELAY.minusNanos(1));
        cache.getSignatureTimestamp("video");
        assertEquals(2, fake.fetches.get());

        // Tried again later, and the new player is used once it can be fetched
        fake.fetchFailure = null;
        fake.code = "player-v2";
        fake.timestamp = "20001";
        advance(Duration.ofNanos(1));
        assertEquals(20001, cache.getSignatureTimestamp("video"));
        assertEquals(3, fake.fetches.get());
    }

    // Failed extractions

    @Test
    void failedExtractionIsRememberedForAWhileOnly() throws Exception {
        fake.timestampFailure = new ParsingException("regex does not match");

        assertSame(fake.timestampFailure, assertThrows(ParsingException.class,
                () -> cache.getSignatureTimestamp("video")));
        // Not extracted again for each call, which is the point of remembering it
        assertSame(fake.timestampFailure, assertThrows(ParsingException.class,
                () -> cache.getSignatureTimestamp("video")));
        advance(FAILURE_TTL.minusNanos(1));
        assertThrows(ParsingException.class, () -> cache.getSignatureTimestamp("video"));
        assertEquals(1, fake.timestampExtractions.get());

        // Then it is extracted again, and a recovery is picked up without a restart
        fake.timestampFailure = null;
        advance(Duration.ofNanos(1));
        assertEquals(20000, cache.getSignatureTimestamp("video"));
        assertEquals(2, fake.timestampExtractions.get());

        // And a success is cached for good
        cache.getSignatureTimestamp("video");
        assertEquals(2, fake.timestampExtractions.get());
    }

    @Test
    void newPlayerForgetsTheFailuresOfTheOldOne() throws Exception {
        fake.timestampFailure = new ParsingException("regex does not match");
        assertThrows(ParsingException.class, () -> cache.getSignatureTimestamp("video"));

        // A different player may well work, even before the failure has expired
        advance(TTL);
        fake.url = "https://www.youtube.com/s/player/hash2/base.js";
        fake.code = "player-v2";
        fake.timestampFailure = null;

        assertEquals(20000, cache.getSignatureTimestamp("video"));
    }

    @Test
    void invalidSignatureTimestampIsAnExceptionAndNotNull() {
        fake.timestamp = "not a number";

        final ParsingException e = assertThrows(ParsingException.class,
                () -> cache.getSignatureTimestamp("video"));

        assertInstanceOf(NumberFormatException.class, e.getCause());
    }

    @Test
    void unexpectedErrorOfAnExtractionIsAParsingException() {
        fake.timestampRuntimeFailure = new IllegalStateException("bug");

        final ParsingException e = assertThrows(ParsingException.class,
                () -> cache.getSignatureTimestamp("video"));

        assertEquals("Could not get signature timestamp", e.getMessage());
        assertSame(fake.timestampRuntimeFailure, e.getCause());
    }

    // Clearing

    @Test
    void clearAllDropsThePlayerTheDataAndTheFailures() throws Exception {
        fake.timestampFailure = new ParsingException("fails");
        assertThrows(ParsingException.class, () -> cache.getSignatureTimestamp("video"));

        cache.clearAll();
        fake.timestampFailure = null;

        // Not remembered although the failure has not expired
        assertEquals(20000, cache.getSignatureTimestamp("video"));
        assertEquals(2, fake.fetches.get());
    }

    // Threads

    @Test
    void concurrentFirstUseFetchesAndExtractsOnce() throws Exception {
        final int callers = 8;
        final ExecutorService executor = Executors.newFixedThreadPool(callers);
        try {
            final CountDownLatch start = new CountDownLatch(1);
            final List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    return cache.getSignatureTimestamp("video");
                }));
            }
            start.countDown();

            for (final Future<Integer> result : results) {
                assertEquals(20000, result.get(10, TimeUnit.SECONDS));
            }
            assertEquals(1, fake.fetches.get());
            assertEquals(1, fake.timestampExtractions.get());
        } finally {
            executor.shutdownNow();
        }
    }
}
