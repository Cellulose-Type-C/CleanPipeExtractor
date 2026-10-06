package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerCache.ThrottlingFunction;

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
    private static final String URL = "https://x.googlevideo.com/videoplayback?a=1&n=OBF&b=2";

    private AtomicLong nanos;
    private FakePlayer fake;
    private YoutubeJavaScriptPlayerCache cache;

    /** Plays the roles of YouTube's player and of the code which extracts data from it. */
    private static final class FakePlayer
            implements YoutubeJavaScriptPlayerCache.CodeFetcher,
            YoutubeJavaScriptPlayerCache.Processor {
        String code = "player-v1";
        ParsingException fetchFailure;
        ParsingException timestampFailure;
        ParsingException throttlingFailure;
        RuntimeException timestampRuntimeFailure;
        String timestamp = "20000";
        String throttlingResult = "DEOBF";
        final AtomicInteger fetches = new AtomicInteger();
        final AtomicInteger timestampExtractions = new AtomicInteger();
        final AtomicInteger signatureExtractions = new AtomicInteger();
        final AtomicInteger throttlingExtractions = new AtomicInteger();
        final AtomicInteger throttlingRuns = new AtomicInteger();
        final List<String> fetchedFor = new ArrayList<>();

        @Override
        public synchronized String fetch(final String videoId) throws ParsingException {
            fetches.incrementAndGet();
            fetchedFor.add(videoId);
            if (fetchFailure != null) {
                throw fetchFailure;
            }
            return code;
        }

        @Override
        public String extractSignatureTimestamp(final String playerCode) throws ParsingException {
            timestampExtractions.incrementAndGet();
            if (timestampFailure != null) {
                throw timestampFailure;
            }
            if (timestampRuntimeFailure != null) {
                throw timestampRuntimeFailure;
            }
            return timestamp;
        }

        @Override
        public String extractSignatureFunction(final String playerCode) {
            signatureExtractions.incrementAndGet();
            return "sig-function-of-" + playerCode;
        }

        @Override
        public ThrottlingFunction extractThrottlingFunction(final String playerCode)
                throws ParsingException {
            throttlingExtractions.incrementAndGet();
            if (throttlingFailure != null) {
                throw throttlingFailure;
            }
            return new ThrottlingFunction("n-of-" + playerCode, "code-of-" + playerCode);
        }

        @Override
        public String runSignatureFunction(final String function, final String signature) {
            return signature.isEmpty() ? null : function + ":" + signature;
        }

        @Override
        public String runThrottlingFunction(final ThrottlingFunction function,
                                            final String parameter) {
            throttlingRuns.incrementAndGet();
            return throttlingResult == null ? null : throttlingResult + "-" + function.name()
                    + "-" + parameter;
        }
    }

    @BeforeEach
    void setUp() {
        nanos = new AtomicLong();
        fake = new FakePlayer();
        cache = new YoutubeJavaScriptPlayerCache(fake, fake, TTL, RETRY_DELAY, FAILURE_TTL,
                nanos::get);
    }

    private void advance(final Duration duration) {
        nanos.addAndGet(duration.toNanos());
    }

    // Fetching and refreshing the player

    @Test
    void playerIsFetchedOnceAndSharedByAllTheData() throws Exception {
        cache.getSignatureTimestamp("video1");
        cache.deobfuscateSignature("video2", "abc");
        cache.getUrlWithThrottlingParameterDeobfuscated("video3", URL);

        assertEquals(1, fake.fetches.get());
        assertEquals(List.of("video1"), fake.fetchedFor);
    }

    @Test
    void nothingIsFetchedForAnUrlWithoutThrottlingParameter() throws Exception {
        final String url = "https://x.googlevideo.com/videoplayback?a=1&b=2";

        assertEquals(url, cache.getUrlWithThrottlingParameterDeobfuscated("video", url));
        assertEquals(0, fake.fetches.get());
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
    void playerIsFetchedAgainAfterTheTimeToLive() throws Exception {
        cache.getSignatureTimestamp("video");

        advance(TTL.minusNanos(1));
        cache.getSignatureTimestamp("video");
        assertEquals(1, fake.fetches.get());

        advance(Duration.ofNanos(1));
        cache.getSignatureTimestamp("video");
        assertEquals(2, fake.fetches.get());
    }

    @Test
    void unchangedPlayerKeepsWhatWasExtractedFromIt() throws Exception {
        cache.getSignatureTimestamp("video");
        cache.getUrlWithThrottlingParameterDeobfuscated("video", URL);

        advance(TTL);
        cache.getSignatureTimestamp("video");
        cache.getUrlWithThrottlingParameterDeobfuscated("video", URL);

        assertEquals(2, fake.fetches.get());
        assertEquals(1, fake.timestampExtractions.get());
        assertEquals(1, fake.throttlingExtractions.get());
        assertEquals(1, fake.throttlingRuns.get());
        assertEquals(1, cache.getThrottlingParametersCacheSize());
    }

    @Test
    void newPlayerReplacesEverythingExtractedFromTheOldOne() throws Exception {
        final String before = cache.getUrlWithThrottlingParameterDeobfuscated("video", URL);
        cache.getSignatureTimestamp("video");
        assertEquals(1, cache.getThrottlingParametersCacheSize());

        advance(TTL);
        fake.code = "player-v2";
        final String after = cache.getUrlWithThrottlingParameterDeobfuscated("video", URL);

        // The result of the function of the old player must not be used with the new one
        assertTrue(before.contains("n-of-player-v1"));
        assertTrue(after.contains("n-of-player-v2"));
        assertEquals(2, fake.throttlingExtractions.get());
        assertEquals(1, cache.getThrottlingParametersCacheSize());

        cache.getSignatureTimestamp("video");
        assertEquals(2, fake.timestampExtractions.get());
    }

    @Test
    void oldPlayerKeepsBeingUsedWhenTheNewOneCannotBeFetched() throws Exception {
        cache.getSignatureTimestamp("video");
        advance(TTL);
        fake.fetchFailure = new ParsingException("offline");

        // No exception, and nothing is extracted again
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
        advance(Duration.ofNanos(1));
        cache.getUrlWithThrottlingParameterDeobfuscated("video", URL);
        assertEquals(3, fake.fetches.get());
        assertEquals(1, fake.throttlingExtractions.get());
        assertTrue(cache.getUrlWithThrottlingParameterDeobfuscated("video", URL)
                .contains("n-of-player-v2"));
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
    void failureOfOneExtractionDoesNotAffectTheOthers() throws Exception {
        fake.throttlingFailure = new ParsingException("no n function");

        assertThrows(ParsingException.class,
                () -> cache.getUrlWithThrottlingParameterDeobfuscated("video", URL));

        assertEquals(20000, cache.getSignatureTimestamp("video"));
        assertEquals("sig-function-of-player-v1:abc", cache.deobfuscateSignature("video", "abc"));
    }

    @Test
    void newPlayerForgetsTheFailuresOfTheOldOne() throws Exception {
        fake.throttlingFailure = new ParsingException("no n function");
        assertThrows(ParsingException.class,
                () -> cache.getUrlWithThrottlingParameterDeobfuscated("video", URL));

        // A different player may well work, even before the failure has expired
        advance(TTL);
        fake.code = "player-v2";
        fake.throttlingFailure = null;

        assertTrue(cache.getUrlWithThrottlingParameterDeobfuscated("video", URL)
                .contains("n-of-player-v2"));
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

    // Throttling parameters

    @Test
    void sameThrottlingParameterIsComputedOnce() throws Exception {
        final String first = cache.getUrlWithThrottlingParameterDeobfuscated("video", URL);
        final String second = cache.getUrlWithThrottlingParameterDeobfuscated("video", URL);

        assertEquals(first, second);
        assertEquals(1, fake.throttlingRuns.get());
        assertEquals(1, cache.getThrottlingParametersCacheSize());
    }

    @Test
    void differentThrottlingParametersAreComputedSeparately() throws Exception {
        final String a = cache.getUrlWithThrottlingParameterDeobfuscated("video",
                "https://x/videoplayback?n=AAA&c=1");
        final String b = cache.getUrlWithThrottlingParameterDeobfuscated("video",
                "https://x/videoplayback?n=BBB&c=1");

        assertEquals("https://x/videoplayback?n=DEOBF-n-of-player-v1-AAA&c=1", a);
        assertEquals("https://x/videoplayback?n=DEOBF-n-of-player-v1-BBB&c=1", b);
        assertEquals(2, cache.getThrottlingParametersCacheSize());
    }

    @Test
    void emptyThrottlingResultIsAnErrorAndIsNotCached() {
        fake.throttlingResult = null;

        assertThrows(ParsingException.class,
                () -> cache.getUrlWithThrottlingParameterDeobfuscated("video", URL));
        assertEquals(0, cache.getThrottlingParametersCacheSize());
    }

    @Test
    void clearingThrottlingParametersKeepsTheFunction() throws Exception {
        cache.getUrlWithThrottlingParameterDeobfuscated("video", URL);

        cache.clearThrottlingParametersCache();
        assertEquals(0, cache.getThrottlingParametersCacheSize());
        cache.getUrlWithThrottlingParameterDeobfuscated("video", URL);

        assertEquals(1, fake.fetches.get());
        assertEquals(1, fake.throttlingExtractions.get());
        assertEquals(2, fake.throttlingRuns.get());
    }

    // Signatures

    @Test
    void signatureFunctionIsExtractedOnce() throws Exception {
        assertEquals("sig-function-of-player-v1:abc", cache.deobfuscateSignature("video", "abc"));
        assertEquals("sig-function-of-player-v1:def", cache.deobfuscateSignature("video", "def"));

        assertEquals(1, fake.signatureExtractions.get());
    }

    @Test
    void signatureFunctionReturningNothingGivesAnEmptySignature() throws Exception {
        assertEquals("", cache.deobfuscateSignature("video", ""));
    }

    // Clearing

    @Test
    void clearAllDropsThePlayerTheDataAndTheFailures() throws Exception {
        fake.timestampFailure = new ParsingException("fails");
        assertThrows(ParsingException.class, () -> cache.getSignatureTimestamp("video"));
        cache.getUrlWithThrottlingParameterDeobfuscated("video", URL);

        cache.clearAll();
        fake.timestampFailure = null;

        // Not remembered although the failure has not expired
        assertEquals(20000, cache.getSignatureTimestamp("video"));
        assertEquals(0, cache.getThrottlingParametersCacheSize());
        assertEquals(2, fake.fetches.get());
    }

    // Threads

    @Test
    void concurrentFirstUseFetchesAndExtractsOnce() throws Exception {
        final int callers = 8;
        final ExecutorService executor = Executors.newFixedThreadPool(callers);
        try {
            final CountDownLatch start = new CountDownLatch(1);
            final List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    return cache.getUrlWithThrottlingParameterDeobfuscated("video", URL);
                }));
            }
            start.countDown();

            for (final Future<String> result : results) {
                assertEquals("https://x.googlevideo.com/videoplayback?a=1&n=DEOBF-n-of-player-v1"
                        + "-OBF&b=2", result.get(10, TimeUnit.SECONDS));
            }
            assertEquals(1, fake.fetches.get());
            assertEquals(1, fake.throttlingExtractions.get());
        } finally {
            executor.shutdownNow();
        }
    }
}
