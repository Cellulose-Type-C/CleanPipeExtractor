package org.schabi.newpipe.extractor.services.youtube;

import static org.schabi.newpipe.extractor.ServiceList.YouTube;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.schabi.newpipe.downloader.DownloaderFactory;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.kiosk.KioskInfo;
import org.schabi.newpipe.extractor.playlist.PlaylistInfo;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeCommentsExtractor;
import org.schabi.newpipe.extractor.services.youtube.search.YoutubeSearchExtractorTest;
import org.schabi.newpipe.extractor.services.youtube.stream.YoutubeStreamExtractorDefaultTest;
import org.schabi.newpipe.extractor.stream.StreamInfo;

import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;

/**
 * Measures how long it takes to turn the recorded responses of YouTube into the objects of the
 * extractor, for a video, a channel, a playlist, a search, the comments and a list of videos. It
 * uses the recordings of the tests, so the network does not matter, and it tells what the parsing
 * costs next to the requests, which take seconds.
 *
 * <p>
 * It only runs when asked for:
 * </p>
 *
 * <pre>
 * ./gradlew :extractor:test -Ddownloader=MOCK -Dbenchmark.parsing=true \
 *     --tests '*YoutubeParsingBenchmarkTest'
 * </pre>
 *
 * <p>
 * {@code -Dbenchmark.iterations} is how many times each is extracted (default 25). The first time
 * is printed apart, as it includes loading the classes. The others are warm, and the median is
 * printed. A few hundred iterations leave enough for a Java Flight Recorder profile of where the
 * time goes. The client version is kept between the iterations, as in a session.
 * </p>
 */
@Tag("benchmark")
@EnabledIfSystemProperty(named = "benchmark.parsing", matches = "true")
class YoutubeParsingBenchmarkTest {

    interface Case {
        void run() throws Exception;
    }

    private static final class Timed extends Downloader {
        final Downloader delegate;
        long nanos;
        long bytes;

        Timed(final Downloader delegate) {
            this.delegate = delegate;
        }

        @Override
        public Response execute(final Request request) throws IOException, ReCaptchaException {
            final long start = System.nanoTime();
            try {
                final Response response = delegate.execute(request);
                bytes += response.responseBody() == null ? 0 : response.responseBody().length();
                return response;
            } finally {
                nanos += System.nanoTime() - start;
            }
        }
    }

    private static void profile(final String label, final Class<?> mockOf, final Case c)
            throws Exception {
        final Timed timed = new Timed(DownloaderFactory.getDownloader(mockOf));
        NewPipe.init(timed);
        final int iterations = Integer.getInteger("benchmark.iterations", 25);
        final long[] total = new long[iterations];
        final long[] io = new long[iterations];
        long bytes = 0;
        for (int i = 0; i < iterations; i++) {
            if (i == 0) {
                YoutubeTestsUtils.ensureStateless();
            } else {
                // Like a session: the client version stays, the rest is forgotten
                YoutubeParsingHelper.setConsentAccepted(false);
                YoutubeParsingHelper.setNumberGenerator(new Random(1));
                YoutubeJavaScriptPlayerManager.clearAllCaches();
                YoutubeStreamHelper.clearVisitorDataCache();
                YoutubeStreamHelper.clearClientHealth();
            }
            timed.nanos = 0;
            timed.bytes = 0;
            final long start = System.nanoTime();
            c.run();
            total[i] = System.nanoTime() - start;
            io[i] = timed.nanos;
            bytes = timed.bytes;
        }
        final long[] sortedTotal = Arrays.copyOfRange(total, 1, iterations);
        Arrays.sort(sortedTotal);
        final long[] parse = new long[iterations - 1];
        for (int i = 1; i < iterations; i++) {
            parse[i - 1] = total[i] - io[i];
        }
        Arrays.sort(parse);
        System.out.printf(Locale.ROOT,
                "BENCHMARK parsing %-10s bytes=%7d  first=%6.1f ms (io %5.1f)  warm median total=%6.1f ms "
                        + "parse=%6.1f ms%n", label, bytes, total[0] / 1e6, io[0] / 1e6,
                sortedTotal[sortedTotal.length / 2] / 1e6, parse[parse.length / 2] / 1e6);
    }

    @Test
    void parsing() throws Exception {
        profile("stream", YoutubeStreamExtractorDefaultTest.DescriptionTestPewdiepie.class,
                () -> StreamInfo.getInfo(YouTube.getStreamExtractor(
                        "https://www.youtube.com/watch?v=7PIMiDcwNvc&t=7483s")));
        profile("channel", YoutubeChannelExtractorTest.Gronkh.class,
                () -> {
                    final var extractor = YouTube.getChannelExtractor(
                            "http://www.youtube.com/@Gronkh");
                    extractor.fetchPage();
                    ChannelInfo.getInfo(extractor);
                });
        profile("playlist", YoutubePlaylistExtractorTest.TimelessPopHits.class,
                () -> {
                    final var extractor = YouTube.getPlaylistExtractor(
                            "http://www.youtube.com/watch?v=lp-EO5I60KA&list="
                                    + "PLMC9KNkIncKtPzgY-5rmhvj7fax8fdxoj");
                    extractor.fetchPage();
                    PlaylistInfo.getInfo(extractor);
                });
        profile("search", YoutubeSearchExtractorTest.All.class,
                () -> {
                    final var extractor = YouTube.getSearchExtractor("test");
                    extractor.fetchPage();
                    SearchInfo.getInfo(extractor);
                });
        profile("comments", YoutubeCommentsExtractorTest.Thomas.class, () -> {
            final YoutubeCommentsExtractor extractor = (YoutubeCommentsExtractor)
                    YouTube.getCommentsExtractor("https://www.youtube.com/watch?v=D00Au7k3i6o");
            extractor.fetchPage();
            extractor.getInitialPage();
        });
        profile("kiosk", YoutubeKioskExtractorTest.Live.class,
                () -> {
                    final var extractor = YouTube.getKioskList().getExtractorById("live", null);
                    extractor.fetchPage();
                    KioskInfo.getInfo(extractor);
                });
    }
}
