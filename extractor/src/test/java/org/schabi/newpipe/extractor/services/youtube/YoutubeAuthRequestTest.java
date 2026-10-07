package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import org.schabi.newpipe.extractor.exceptions.NotSignedInException;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Checks which requests carry the account of the user, and which must not, with a scripted
 * YouTube.
 */
class YoutubeAuthRequestTest {

    private static final String VIDEO_ID = "abcdefghijk";

    private record Sent(String url, Map<String, List<String>> headers, String body) {
        boolean hasAccount() {
            return headers.containsKey("Authorization")
                    || headers.getOrDefault("Cookie", List.of()).stream()
                    .anyMatch(cookie -> cookie.contains("SAPISID"));
        }
    }

    private static final class ScriptedYoutube extends Downloader {
        final List<Sent> sent = new ArrayList<>();
        String accountMenu = "{}";
        /** What the player requests are answered with, or null for a playable video. */
        String playerAnswer;
        // The extractor refuses answers which are too short to be real
        String search = "{\"responseContext\":{\"serviceTrackingParams\":[]},"
                + "\"contents\":{\"twoColumnSearchResultsRenderer\":{}}}";

        @Override
        public Response execute(final Request request) {
            final String body = request.dataToSend() == null ? ""
                    : new String(request.dataToSend(), StandardCharsets.UTF_8);
            sent.add(new Sent(request.url(), request.headers(), body));

            final String url = request.url();
            if (url.endsWith("/sw.js")) {
                return response("INNERTUBE_CONTEXT_CLIENT_VERSION\":\"2.20260101.00.00\"");
            }
            if (url.contains("/visitor_id")) {
                return response("{\"responseContext\":{\"visitorData\":\"visitor-"
                        + "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx\"}}");
            }
            if (url.contains("/account/account_menu")) {
                return response(accountMenu);
            }
            if (url.contains("/search")) {
                return response(search);
            }
            if (playerAnswer != null && url.contains("/player")) {
                return response(playerAnswer);
            }
            return response("{\"playabilityStatus\":{\"status\":\"OK\"},"
                    + "\"videoDetails\":{\"videoId\":\"" + VIDEO_ID + "\"},"
                    + "\"streamingData\":{\"adaptiveFormats\":[{\"itag\":137}]}}");
        }

        private static Response response(final String body) {
            return new Response(200, "OK", Map.of("Content-Type", List.of("application/json")),
                    body, "https://www.youtube.com/youtubei/v1/x");
        }

        List<Sent> sentTo(final String part) {
            return sent.stream().filter(s -> s.url().contains(part)).toList();
        }
    }

    private static final class Account implements YoutubeAuthProvider {
        final AtomicInteger rejections = new AtomicInteger();
        Map<String, String> cookies = new LinkedHashMap<>(Map.of(
                "SAPISID", "sapisid-value", "__Secure-3PAPISID", "three-p-value",
                "SID", "sid-value"));
        String onBehalfOfUser;

        @Override
        public Map<String, String> getCookies() {
            return cookies;
        }

        @Override
        public String getOnBehalfOfUser() {
            return onBehalfOfUser;
        }

        @Override
        public void onSessionRejected() {
            rejections.incrementAndGet();
        }
    }

    private ScriptedYoutube youtube;
    private Account account;

    @BeforeEach
    void setUp() {
        youtube = new ScriptedYoutube();
        account = new Account();
        NewPipe.init(youtube);
        YoutubeParsingHelper.resetClientVersion();
        YoutubeStreamHelper.clearVisitorDataCache();
        YoutubeStreamHelper.clearClientHealth();
        YoutubeRemoteConfig.reset();
        YoutubeAuth.resetClocks();
        YoutubeAuth.setProvider(account);
    }

    @AfterEach
    void tearDown() {
        YoutubeAuth.setProvider(null);
        YoutubeParsingHelper.resetClientVersion();
        YoutubeStreamHelper.clearVisitorDataCache();
    }

    private void search() throws Exception {
        YoutubeParsingHelper.getJsonPostResponse("search", "{}".getBytes(StandardCharsets.UTF_8),
                Localization.DEFAULT);
    }

    // Website requests

    @Test
    void searchCarriesTheAccount() throws Exception {
        search();

        final Sent sent = youtube.sentTo("/youtubei/v1/search").get(0);
        assertTrue(sent.url().startsWith("https://www.youtube.com/"));
        assertTrue(sent.headers().get("Authorization").get(0).startsWith("SAPISIDHASH "));
        assertTrue(sent.headers().get("Cookie").get(0).contains("SAPISID=sapisid-value"));
        assertTrue(sent.headers().get("Cookie").get(0).contains("SOCS="));
        assertEquals(List.of("https://www.youtube.com"), sent.headers().get("X-Origin"));
    }

    @Test
    void searchIsAnonymousWhenNobodyIsSignedIn() throws Exception {
        account.cookies = Map.of();

        search();

        assertFalse(youtube.sentTo("/youtubei/v1/search").get(0).hasAccount());
    }

    @Test
    void searchIsAnonymousWithoutAProvider() throws Exception {
        YoutubeAuth.setProvider(null);

        search();

        assertFalse(youtube.sentTo("/youtubei/v1/search").get(0).hasAccount());
    }

    @Test
    void sessionWhichYouTubeRefusesIsReported() throws Exception {
        youtube.search = "{\"responseContext\":{\"mainAppWebResponseContext\":"
                + "{\"loggedOut\":true,\"trackingParam\":\"xxxxxxxxxxxxxxxxxxxx\"}}}";

        search();

        assertEquals(1, account.rejections.get());
    }

    @Test
    void sessionWhichYouTubeAcceptsIsNotReported() throws Exception {
        youtube.search = "{\"responseContext\":{\"mainAppWebResponseContext\":"
                + "{\"loggedOut\":false,\"trackingParam\":\"xxxxxxxxxxxxxxxxxxxx\"}}}";

        search();

        assertEquals(0, account.rejections.get());
    }

    @Test
    void searchContinuationAndAccountMenuCarryTheAccount() throws Exception {
        YoutubeParsingHelper.getJsonPostResponse("search",
                List.of("key=value"), "{}".getBytes(StandardCharsets.UTF_8), Localization.DEFAULT);
        youtube.accountMenu = "{\"responseContext\":{\"mainAppWebResponseContext\":"
                + "{\"loggedOut\":false,\"trackingParam\":\"xxxxxxxxxxxxxxxxxxxx\"}}}";
        new YoutubeService(0).getAccountInfo();

        assertTrue(youtube.sentTo("/youtubei/v1/search").get(0).hasAccount());
        assertTrue(youtube.sentTo("/account/account_menu").get(0).hasAccount());
    }

    @Test
    void everythingElseStaysAnonymous() throws Exception {
        account.onBehalfOfUser = "1234567890";

        // The comments, the channels, the playlists and the related videos
        for (final String endpoint : List.of("next", "browse", "guide", "get_transcript")) {
            YoutubeParsingHelper.getJsonPostResponse(endpoint,
                    "{}".getBytes(StandardCharsets.UTF_8), Localization.DEFAULT);
            YoutubeParsingHelper.getJsonPostResponse(endpoint, List.of("key=value"),
                    "{}".getBytes(StandardCharsets.UTF_8), Localization.DEFAULT);
        }
        YoutubeStreamHelper.getWebMetadataPlayerResponse(Localization.DEFAULT,
                ContentCountry.DEFAULT, VIDEO_ID);

        for (final Sent sent : youtube.sent) {
            assertFalse(sent.hasAccount(), sent.url());
            assertFalse(sent.headers().containsKey("X-Goog-PageId"), sent.url());
            assertFalse(sent.body().contains("onBehalfOfUser"), sent.url());
        }
        assertFalse(youtube.sentTo("/youtubei/v1/next").isEmpty());
        assertFalse(youtube.sentTo("/youtubei/v1/browse").isEmpty());
    }

    @Test
    void anonymousRequestsNeverReportASessionWhichYouTubeRefuses() throws Exception {
        // Anonymous requests are answered as such, which says nothing about the session
        youtube.search = "{\"responseContext\":{\"mainAppWebResponseContext\":"
                + "{\"loggedOut\":true,\"trackingParam\":\"xxxxxxxxxxxxxxxxxxxx\"}}}";

        YoutubeParsingHelper.getJsonPostResponse("next", "{}".getBytes(StandardCharsets.UTF_8),
                Localization.DEFAULT);

        assertEquals(0, account.rejections.get());
    }

    // Requests which must never carry it

    @Test
    void playerRequestsOfTheMobileClientsNeverCarryTheAccount() throws Exception {
        account.onBehalfOfUser = "1234567890";

        YoutubeStreamHelper.getPlayerResponse(ContentCountry.DEFAULT, Localization.DEFAULT,
                VIDEO_ID);

        assertFalse(youtube.sent.isEmpty());
        for (final Sent sent : youtube.sent) {
            assertFalse(sent.hasAccount(), sent.url() + " " + sent.headers());
            assertFalse(sent.headers().containsKey("X-Goog-PageId"), sent.url());
            assertFalse(sent.body().contains("onBehalfOfUser"), sent.url());
        }
    }

    @Test
    void accountIsOnlyEverSentToTheYouTubeHosts() throws Exception {
        search();
        YoutubeStreamHelper.getWebMetadataPlayerResponse(Localization.DEFAULT,
                ContentCountry.DEFAULT, VIDEO_ID);
        YoutubeStreamHelper.getPlayerResponse(ContentCountry.DEFAULT, Localization.DEFAULT,
                VIDEO_ID);

        for (final Sent sent : youtube.sent) {
            if (sent.hasAccount()) {
                assertTrue(sent.url().startsWith("https://www.youtube.com/")
                        || sent.url().startsWith("https://music.youtube.com/"), sent.url());
            }
        }
    }

    // Visitor data

    @Test
    void changingTheAccountMakesNewVisitorDataBeRequested() throws Exception {
        final YoutubeService service = new YoutubeService(0);
        YoutubeStreamHelper.getPlayerResponse(ContentCountry.DEFAULT, Localization.DEFAULT,
                VIDEO_ID);
        final int first = youtube.sentTo("/visitor_id").size();
        YoutubeStreamHelper.getPlayerResponse(ContentCountry.DEFAULT, Localization.DEFAULT,
                VIDEO_ID);
        assertEquals(first, youtube.sentTo("/visitor_id").size());

        service.setAuthProvider(account);
        YoutubeStreamHelper.getPlayerResponse(ContentCountry.DEFAULT, Localization.DEFAULT,
                VIDEO_ID);

        assertEquals(first * 2, youtube.sentTo("/visitor_id").size());
    }

    // Who is signed in

    private static final String ACCOUNT_MENU = "{\"responseContext\":{\"mainAppWebResponseContext\":"
            + "{\"loggedOut\":false}},\"actions\":[{\"openPopupAction\":{\"popup\":"
            + "{\"multiPageMenuRenderer\":{\"header\":{\"activeAccountHeaderRenderer\":{"
            + "\"accountName\":{\"simpleText\":\"Test User\"},"
            + "\"email\":{\"runs\":[{\"text\":\"test@example.org\"}]},"
            + "\"channelHandle\":{\"simpleText\":\"@testuser\"},"
            + "\"accountPhoto\":{\"thumbnails\":[{\"url\":\"https://yt3.ggpht.com/small=s48\"},"
            + "{\"url\":\"https://yt3.ggpht.com/big=s88\"}]}}}}}}}]}";

    private YoutubeService service() {
        return new YoutubeService(0);
    }

    @Test
    void accountInfoIsReadFromTheAccountMenu() throws Exception {
        youtube.accountMenu = ACCOUNT_MENU;

        final YoutubeAccountInfo info = service().getAccountInfo();

        assertEquals("Test User", info.name());
        assertEquals("@testuser", info.handle());
        assertEquals("test@example.org", info.email());
        assertEquals("https://yt3.ggpht.com/big=s88", info.avatarUrl());
        // And the request was the one of the account
        assertTrue(youtube.sentTo("/account/account_menu").get(0).hasAccount());
    }

    @Test
    void accountInfoOfAMenuWeDoNotKnowIsEmptyButValid() throws Exception {
        youtube.accountMenu = "{\"responseContext\":{\"mainAppWebResponseContext\":"
                + "{\"loggedOut\":false}},\"actions\":[{\"somethingElse\":{}}]}";

        final YoutubeAccountInfo info = service().getAccountInfo();

        assertNull(info.name());
        assertNull(info.avatarUrl());
    }

    @Test
    void accountInfoOfARefusedSessionIsAnError() {
        youtube.accountMenu = "{\"responseContext\":{\"mainAppWebResponseContext\":"
                + "{\"loggedOut\":true}}}";

        assertThrows(NotSignedInException.class, () -> service().getAccountInfo());
        // YouTube refusing it is also reported to the application
        assertEquals(1, account.rejections.get());
    }

    @Test
    void accountInfoWithoutAnAccountNeedsNoRequest() {
        account.cookies = Map.of();

        assertThrows(NotSignedInException.class, () -> service().getAccountInfo());
        assertTrue(youtube.sent.isEmpty());
    }

    @Test
    void serviceKnowsIfSomeoneIsSignedIn() {
        assertTrue(service().isSignedIn());

        account.cookies = Map.of();

        assertFalse(service().isSignedIn());
        assertNotNull(service());
    }

    // The age restriction of a video

    private void answerWithAnAgeRestriction() {
        youtube.playerAnswer = "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\","
                + "\"reason\":\"Sign in to confirm your age\"},\"videoDetails\":{}}";
    }

    @Test
    void ageRestrictedVideoSaysItNeedsSigningInOnlyIfNobodyIsSignedIn() {
        answerWithAnAgeRestriction();
        account.cookies = Map.of();

        final Exception anonymous = assertThrows(
                AgeRestrictedContentException.class,
                () -> ServiceList.YouTube
                        .getStreamExtractor("https://www.youtube.com/watch?v=" + VIDEO_ID)
                        .fetchPage());

        assertTrue(anonymous.getMessage().contains("anonymously"), anonymous.getMessage());
    }

    @Test
    void ageRestrictedVideoOfASignedInUserWithAnEngineSaysTheAccountCanNotPlayIt() {
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(program -> {
            throw new IllegalStateException("not needed, the account clients are not served");
        });
        // The account clients get the age restriction too
        youtube.playerAnswer = "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\","
                + "\"reason\":\"Sign in to confirm your age\"},\"videoDetails\":{}}";
        try {
            final Exception signedIn = assertThrows(AgeRestrictedContentException.class,
                    () -> ServiceList.YouTube
                            .getStreamExtractor("https://www.youtube.com/watch?v=" + VIDEO_ID)
                            .fetchPage());

            assertTrue(signedIn.getMessage().contains("with this account"),
                    signedIn.getMessage());
        } finally {
            YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(null);
        }
    }

    @Test
    void ageRestrictedVideoDoesNotTellToSignInWhenSignedIn() {
        answerWithAnAgeRestriction();

        final Exception signedIn = assertThrows(
                AgeRestrictedContentException.class,
                () -> ServiceList.YouTube
                        .getStreamExtractor("https://www.youtube.com/watch?v=" + VIDEO_ID)
                        .fetchPage());

        assertFalse(signedIn.getMessage().contains("anonymously"), signedIn.getMessage());
        // The reason is that the app has no JavaScript engine, which is not in this test
        assertTrue(signedIn.getMessage().contains("JavaScript engine"), signedIn.getMessage());
    }
}
