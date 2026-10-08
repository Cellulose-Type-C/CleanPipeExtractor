package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.YOUTUBEI_V1_GAPIS_URL;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.YOUTUBEI_V1_URL;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.generateConsentCookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tests what the warm-up of the YouTube service sends, without network access: a scripted
 * {@link Downloader} plays the role of YouTube.
 */
class YoutubeWarmUpTest {

    /** Answers the requests of the warm-up the way YouTube would. */
    private static final class ScriptedYoutube extends Downloader {
        /** The cookie of each HEAD request, by its URL: the connection which it opened. */
        final Map<String, String> connections = new ConcurrentHashMap<>();
        final AtomicInteger headRequests = new AtomicInteger();
        final AtomicInteger visitorRequests = new AtomicInteger();
        volatile boolean refuseConnections;

        @Override
        public Response execute(final Request request) throws IOException, ReCaptchaException {
            final String url = request.url();
            if (url.equals("https://www.youtube.com/sw.js")) {
                return new Response(200, "OK", Map.of(),
                        "\"INNERTUBE_CONTEXT_CLIENT_VERSION\":\"2.20260101.00.00\"", url);
            }
            if (url.contains("/visitor_id")) {
                visitorRequests.incrementAndGet();
                return new Response(200, "OK", Map.of(),
                        "{\"responseContext\":{\"visitorData\":\"visitor-of-the-warm-up-xxxxxxxxxx"
                                + "xxxxxxxxxx\"}}", url);
            }
            if ("HEAD".equals(request.httpMethod())) {
                headRequests.incrementAndGet();
                connections.put(url, request.headers().get("Cookie").get(0));
                if (refuseConnections) {
                    throw new IOException("Connection refused");
                }
                return new Response(404, "Not Found", Map.of(), "", url);
            }
            throw new IOException("Not scripted: " + request.httpMethod() + " " + url);
        }
    }

    private ScriptedYoutube youtube;

    @BeforeEach
    void setUp() {
        youtube = new ScriptedYoutube();
        NewPipe.init(youtube);
        YoutubeTestsUtils.ensureStateless();
    }

    private static void warmUp() throws Exception {
        YoutubeStreamHelper.warmUp(Localization.DEFAULT, ContentCountry.DEFAULT);
    }

    @Test
    void warmUpOpensAConnectionToEachHostOfTheRequests() throws Exception {
        warmUp();

        assertEquals(2, youtube.headRequests.get());
        assertEquals(Map.of(YOUTUBEI_V1_URL, generateConsentCookie(),
                YOUTUBEI_V1_GAPIS_URL, generateConsentCookie()), youtube.connections);
    }

    @Test
    void connectionsAreOpenedAgainWhenTheVisitorDataIsAlreadyCached() throws Exception {
        warmUp();
        final int visitorRequestsOfTheFirstWarmUp = youtube.visitorRequests.get();

        // The connections are closed when they are idle for a while, so they are not taken for
        // granted just because the visitorData is still cached
        warmUp();

        assertEquals(4, youtube.headRequests.get());
        assertEquals(visitorRequestsOfTheFirstWarmUp, youtube.visitorRequests.get());
    }

    @Test
    void visitorDataIsRequestedAgainAfterTheNetworkChanged() throws Exception {
        warmUp();
        final int visitorRequestsOnTheFirstNetwork = youtube.visitorRequests.get();
        assertTrue(visitorRequestsOnTheFirstNetwork > 0);

        new YoutubeService(0).onNetworkChanged();
        warmUp();

        // Twice as many, as each client asked once on each of the two networks
        assertEquals(2 * visitorRequestsOnTheFirstNetwork, youtube.visitorRequests.get());
    }

    @Test
    void aConnectionWhichIsRefusedDoesNotFailTheWarmUp() throws Exception {
        youtube.refuseConnections = true;

        assertDoesNotThrow(YoutubeWarmUpTest::warmUp);

        assertEquals(2, youtube.headRequests.get());
        assertTrue(youtube.visitorRequests.get() > 0, "The visitorData is still requested");
    }
}
