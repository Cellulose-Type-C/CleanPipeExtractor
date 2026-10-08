package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.schabi.newpipe.downloader.DownloaderFactory;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.stream.StreamInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.annotation.Nonnull;

/**
 * Measures how long the streams of videos take to be extracted from YouTube, and how many requests
 * that takes, to compare two versions of the extractor on the same network.
 *
 * <p>
 * It is not a test of behaviour: it needs the network, and the times depend on it, so it only
 * runs when asked for, with the real downloader:
 * </p>
 *
 * <pre>
 * ./gradlew :extractor:test -Ddownloader=REAL -Dbenchmark=true --tests '*YoutubeStreamBenchmarkTest'
 * </pre>
 *
 * <p>
 * The videos are {@code -Dbenchmark.videos} (comma separated) and the number of rounds is
 * {@code -Dbenchmark.rounds} (default 3). Each round starts with empty caches, as the first video of
 * an app session does, and then extracts the videos again with the caches kept. The requests are
 * printed with their time, without their query strings, which carry the keys and the cookies.
 * The challenges are solved with Node.js, which is faster than the engine of the app, so only the
 * requests and the times around them are comparable with the app.
 * </p>
 *
 * <p>
 * To compare two versions, run it on each one with the same network, and alternate them, as the
 * times of a single run are noisy.
 * </p>
 */
@Tag("benchmark")
@EnabledIfSystemProperty(named = "benchmark", matches = "true")
class YoutubeStreamBenchmarkTest {

    private static final String DEFAULT_VIDEOS = "dQw4w9WgXcQ,9bZkp7q19f0,kJQP7kiw5Fk";

    private static TimingDownloader downloader;

    @BeforeAll
    static void setUp() {
        assumeTrue("REAL".equalsIgnoreCase(System.getProperty("downloader", "REAL")),
                "The benchmark needs the real downloader");
        downloader = new TimingDownloader(DownloaderFactory.getDownloader(
                YoutubeStreamBenchmarkTest.class));
        NewPipe.init(downloader);
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(new NodeJavaScriptRuntime());
    }

    @AfterAll
    static void tearDown() {
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(null);
        YoutubeTestsUtils.ensureStateless();
    }

    @Test
    void streamsOfTheVideos() throws Exception {
        final List<String> videos = List.of(
                System.getProperty("benchmark.videos", DEFAULT_VIDEOS).split(","));
        final int rounds = Integer.getInteger("benchmark.rounds", 3);
        // Whether the warm-up which the application does at launch runs before the first round
        final boolean warmUp = Boolean.getBoolean("benchmark.warmup");

        for (int round = 1; round <= rounds; round++) {
            YoutubeTestsUtils.ensureStateless();
            if (warmUp) {
                final long start = System.nanoTime();
                ServiceList.YouTube.warmUp();
                System.out.printf(Locale.ROOT, "BENCHMARK warm-up %d ms%n",
                        (System.nanoTime() - start) / 1_000_000);
            }
            extractAll("round " + round + " cold", videos);
            extractAll("round " + round + " warm", videos);
        }
    }

    private static void extractAll(final String label, final List<String> videos)
            throws Exception {
        for (final String videoId : videos) {
            final String url = "https://www.youtube.com/watch?v=" + videoId.trim();
            downloader.startTimer();
            final long start = System.nanoTime();
            final StreamInfo info = StreamInfo.getInfo(url);
            final long millis = (System.nanoTime() - start) / 1_000_000;

            assertFalse(info.getAudioStreams().isEmpty(), "No audio streams for " + url);
            System.out.printf(Locale.ROOT, "BENCHMARK %s %s: %d ms, %d requests, %d video, %d audio"
                            + "%n", label, videoId.trim(), millis, downloader.requests(),
                    info.getVideoOnlyStreams().size() + info.getVideoStreams().size(),
                    info.getAudioStreams().size());
            downloader.printRequests();
        }
    }

    /** Passes the requests on and remembers how long each one took. */
    private static final class TimingDownloader extends Downloader {
        private final Downloader delegate;
        private final List<String> lines = new ArrayList<>();
        private int count;

        TimingDownloader(final Downloader delegate) {
            this.delegate = delegate;
        }

        void startTimer() {
            synchronized (lines) {
                lines.clear();
                count = 0;
            }
        }

        int requests() {
            synchronized (lines) {
                return count;
            }
        }

        void printRequests() {
            synchronized (lines) {
                lines.forEach(line -> System.out.println("    " + line));
            }
        }

        @Override
        public Response execute(@Nonnull final Request request)
                throws IOException, ReCaptchaException {
            final long start = System.nanoTime();
            try {
                return delegate.execute(request);
            } finally {
                final long millis = (System.nanoTime() - start) / 1_000_000;
                final String url = request.url();
                final String withoutQuery = url.contains("?") ? url.substring(0, url.indexOf('?'))
                        : url;
                synchronized (lines) {
                    count++;
                    lines.add(String.format(Locale.ROOT, "%s %s %d ms", request.httpMethod(),
                            withoutQuery, millis));
                }
            }
        }
    }
}
