package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeSearchExtractor;

import java.util.List;
import java.util.Map;

/**
 * The shape of the responses is the one YouTube gives, as recorded in October 2026 for a search
 * which is hidden from anonymous users.
 */
class YoutubeSearchAgeConfirmationTest {

    private static String gate(final String title, final String body, final String button) {
        return "{\"responseContext\":{\"mainAppWebResponseContext\":{\"loggedOut\":true}},"
                + "\"contents\":{\"twoColumnSearchResultsRenderer\":{\"primaryContents\":"
                + "{\"sectionListRenderer\":{\"contents\":[{\"itemSectionRenderer\":{\"contents\":"
                + "[{\"backgroundPromoRenderer\":{\"title\":{\"runs\":[{\"text\":\"" + title
                + "\"}]},\"bodyText\":{\"runs\":[{\"text\":\"" + body + "\"}]},"
                + "\"icon\":{\"iconType\":\"EMPTY_SEARCH\"},\"ctaButton\":{\"buttonRenderer\":"
                + "{\"style\":\"STYLE_MONO_FILLED\",\"text\":{\"runs\":[{\"text\":\"" + button
                + "\"}]},\"navigationEndpoint\":{\"signInEndpoint\":{\"hack\":true,"
                + "\"nextEndpoint\":{\"browseEndpoint\":{\"browseId\":\"FEwhat_to_watch\"}}}}}},"
                + "\"style\":{\"value\":\"BACKGROUND_PROMO_STYLE_TYPE_FULL_HEIGHT\"}}}]}}]}}}}}";
    }

    private static final String RESULTS = "{\"responseContext\":{},\"contents\":"
            + "{\"twoColumnSearchResultsRenderer\":{\"primaryContents\":{\"sectionListRenderer\":"
            + "{\"contents\":[{\"itemSectionRenderer\":{\"contents\":[{\"videoRenderer\":"
            + "{\"videoId\":\"abcdefghijk\"}}]}}]}}}}}";

    private static final String NO_RESULTS = "{\"responseContext\":{},\"contents\":"
            + "{\"twoColumnSearchResultsRenderer\":{\"primaryContents\":{\"sectionListRenderer\":"
            + "{\"contents\":[{\"itemSectionRenderer\":{\"contents\":[{\"backgroundPromoRenderer\":"
            + "{\"title\":{\"runs\":[{\"text\":\"No results found\"}]},"
            + "\"icon\":{\"iconType\":\"EMPTY_SEARCH\"}}}]}}]}}}}}";

    private static JsonObject json(final String text) throws Exception {
        return JsonParser.object().from(text);
    }

    @Test
    void gateIsRecognizedInEnglish() throws Exception {
        assertTrue(YoutubeSearchExtractor.isHiddenBehindAgeConfirmation(json(gate(
                "Confirm your age", "These results may be inappropriate for some users.",
                "Sign in"))));
    }

    @Test
    void gateIsRecognizedInAnyLanguage() throws Exception {
        assertTrue(YoutubeSearchExtractor.isHiddenBehindAgeConfirmation(json(gate(
                "Alter bestätigen", "Diese Ergebnisse sind möglicherweise unangemessen.",
                "Anmelden"))));
        assertTrue(YoutubeSearchExtractor.isHiddenBehindAgeConfirmation(json(gate(
                "आयु की पुष्टि करें", "ये नतीजे", "साइन इन करें"))));
    }

    @Test
    void resultsAreNotAGate() throws Exception {
        assertFalse(YoutubeSearchExtractor.isHiddenBehindAgeConfirmation(json(RESULTS)));
    }

    @Test
    void searchWithoutResultsIsNotAGate() throws Exception {
        assertFalse(YoutubeSearchExtractor.isHiddenBehindAgeConfirmation(json(NO_RESULTS)));
    }

    @Test
    void emptyResponsesAreNotAGate() throws Exception {
        assertFalse(YoutubeSearchExtractor.isHiddenBehindAgeConfirmation(new JsonObject()));
        assertFalse(YoutubeSearchExtractor.isHiddenBehindAgeConfirmation(json(
                "{\"contents\":{\"twoColumnSearchResultsRenderer\":{\"primaryContents\":"
                        + "{\"sectionListRenderer\":{\"contents\":[]}}}}}")));
    }

    @Test
    void promoNextToResultsIsNotAGate() throws Exception {
        // A promo which is only one of the things in the first section does not hide the results
        final String withResults = gate("Confirm your age", "x", "Sign in")
                .replace("\"contents\":[{\"backgroundPromoRenderer\"",
                        "\"contents\":[{\"videoRenderer\":{\"videoId\":\"abcdefghijk\"}},"
                                + "{\"backgroundPromoRenderer\"");

        assertFalse(YoutubeSearchExtractor.isHiddenBehindAgeConfirmation(json(withResults)));
    }

    // Through the extractor

    private static final class Search extends Downloader {
        String answer;

        @Override
        public Response execute(final Request request) {
            final String url = request.url();
            final String body;
            if (url.endsWith("/sw.js")) {
                body = "INNERTUBE_CONTEXT_CLIENT_VERSION\":\"2.20260101.00.00\"";
            } else {
                body = answer;
            }
            return new Response(200, "OK", Map.of("Content-Type", List.of("application/json")),
                    body, url);
        }
    }

    private final Search search = new Search();

    @BeforeEach
    void setUp() {
        NewPipe.init(search);
        YoutubeParsingHelper.resetClientVersion();
    }

    @AfterEach
    void tearDown() {
        YoutubeParsingHelper.resetClientVersion();
    }

    @Test
    void searchHiddenBehindTheGateFailsWithAnAgeRestrictionError() throws Exception {
        search.answer = gate("Confirm your age", "These results may be inappropriate for some "
                + "users.", "Sign in");

        assertThrows(AgeRestrictedContentException.class,
                () -> ServiceList.YouTube.getSearchExtractor("some query").fetchPage());
    }

    @Test
    void searchWithoutResultsStillSucceeds() throws Exception {
        search.answer = NO_RESULTS;

        ServiceList.YouTube.getSearchExtractor("nothing to be found").fetchPage();
    }
}
