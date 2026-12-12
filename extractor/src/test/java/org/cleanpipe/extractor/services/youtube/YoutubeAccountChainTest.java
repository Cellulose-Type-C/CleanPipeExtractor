package org.cleanpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.cleanpipe.extractor.NewPipe;
import org.cleanpipe.extractor.ServiceList;
import org.cleanpipe.extractor.downloader.Downloader;
import org.cleanpipe.extractor.downloader.Request;
import org.cleanpipe.extractor.downloader.Response;
import org.cleanpipe.extractor.exceptions.AgeRestrictedContentException;
import org.cleanpipe.extractor.exceptions.ParsingException;
import org.cleanpipe.extractor.stream.VideoStream;
import org.cleanpipe.extractor.localization.ContentCountry;
import org.cleanpipe.extractor.localization.Localization;
import org.cleanpipe.extractor.services.youtube.YoutubeStreamHelper.PlayerResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The streams of a video for the account of a signed in user, which are asked for once the
 * clients without an account refused the video, with a scripted YouTube.
 *
 * <p>
 * The session of the account comes from the page of the video, see
 * {@link YoutubeAccountSession}, and the request of the client which takes the account must be
 * the one yt-dlp sends, as YouTube refuses one whose parts do not belong together with "The page
 * needs to be reloaded".
 * </p>
 */
class YoutubeAccountChainTest {

    private static final String VIDEO_ID = "abcdefghijk";

    /** The page of a video which the account may watch, for the Google account itself. */
    private static String watchPage(final String dataSyncId, final String sessionIndex,
                                    final boolean loggedIn, final String playability) {
        return "<html><script>var a = {\"x\":\"}\"};"
                + "ytcfg.set({\"CLIENT_CANARY_STATE\":\"none\",\"other\":\"with } and {\"});"
                + "ytcfg.set({\"VISITOR_DATA\":\"page-visitor\","
                + (dataSyncId == null ? "" : "\"DATASYNC_ID\":\"" + dataSyncId + "\",")
                + (sessionIndex == null ? "" : "\"SESSION_INDEX\":" + sessionIndex + ",")
                + "\"LOGGED_IN\":" + loggedIn + "});"
                + "var ytInitialPlayerResponse = {\"playabilityStatus\":" + playability
                + ",\"videoDetails\":{\"videoId\":\"" + VIDEO_ID + "\"}};"
                + "var meta = 1;</script></html>";
    }

    private static final String OK = "{\"status\":\"OK\"}";
    private static final String PAGE = watchPage("user-session||", "\"0\"", true, OK);

    private record Sent(String url, Map<String, List<String>> headers, JsonObject body) {
        String clientName() {
            return body.getObject("context").getObject("client").getString("clientName");
        }

        boolean isPlayer() {
            return url.contains("/youtubei/v1/player");
        }

        boolean isAccountPlayer() {
            return isPlayer() && url.startsWith("https://www.youtube.com/");
        }
    }

    private static final class ScriptedYoutube extends Downloader {
        final List<Sent> sent = new ArrayList<>();
        /** What each client is answered with, by client name. */
        final Map<String, String> playerAnswers = new HashMap<>();

        /** The page of the video for the account. */
        String watchPage = PAGE;
        /** The JavaScript player, whose signature timestamp is sent. */
        String player = "var x = {signatureTimestamp:20728};";
        Map<String, List<String>> watchPageHeaders = Map.of("Set-Cookie", List.of(
                "VISITOR_INFO1_LIVE=page-visitor-id; Domain=.youtube.com; Path=/; Secure",
                "YSC=page-ysc; Domain=.youtube.com; Path=/",
                "LOGIN_INFO=; Domain=.youtube.com; Expires=Thu, 11-Jan-2024 13:56:39 GMT"));
        final List<Sent> watchPageRequests = new ArrayList<>();
        /** The page of YouTube Studio, which gives the context of its client. */
        String studioPage = "<script>ytcfg.set({\"INNERTUBE_CONTEXT_CLIENT_NAME\":62,"
                + "\"INNERTUBE_CONTEXT\":{\"client\":{\"clientName\":\"WEB_CREATOR\","
                + "\"clientVersion\":\"1.20990101.00.00\",\"userAgent\":\"Studio Agent/1.0\","
                + "\"hl\":\"de\"},\"request\":{\"useSsl\":true}}});</script>";
        final List<Sent> studioPageRequests = new ArrayList<>();
        IOException watchPageError;
        String safariPage = "<html>no configuration</html>";
        String hlsBody = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1200000,"
                + "RESOLUTION=1280x720,CODECS=\"avc1.64001f,mp4a.40.2\"\n720.m3u8\n";
        int hlsStatus = 200;
        final List<Sent> hlsRequests = new ArrayList<>();

        @Override
        public Response execute(final Request request) throws IOException {
            final String url = request.url();
            if (url.contains("iframe_api")) {
                return text("var a = \"https:\\/\\/www.youtube.com\\/s\\/player\\/abcd1234\\/w.js\"");
            }
            if (url.contains("base.js")) {
                return text(player);
            }
            if (url.endsWith("/sw.js")) {
                return text("INNERTUBE_CONTEXT_CLIENT_VERSION\":\"2.20260101.00.00\"");
            }
            if (url.equals("https://www.youtube.com")) {
                return new Response(200, "OK", Map.of(), safariPage, url);
            }
            if (url.startsWith("https://manifest.googlevideo.com/")) {
                hlsRequests.add(new Sent(url, request.headers(), new JsonObject()));
                return new Response(hlsStatus, "scripted", Map.of(), hlsBody, url);
            }
            if (url.startsWith("https://studio.youtube.com")) {
                studioPageRequests.add(new Sent(url, request.headers(), new JsonObject()));
                return new Response(200, "OK", Map.of("Content-Type", List.of("text/html")),
                        studioPage, url);
            }
            if (url.contains("/watch?v=")) {
                watchPageRequests.add(new Sent(url, request.headers(), new JsonObject()));
                if (watchPageError != null) {
                    throw watchPageError;
                }
                final Map<String, List<String>> headers = new HashMap<>(watchPageHeaders);
                headers.put("Content-Type", List.of("text/html"));
                return new Response(200, "OK", headers, watchPage, url);
            }
            final JsonObject body;
            try {
                body = JsonParser.object().from(new String(request.dataToSend(),
                        StandardCharsets.UTF_8));
            } catch (final Exception e) {
                throw new IllegalStateException(url, e);
            }
            final Sent entry = new Sent(url, request.headers(), body);
            sent.add(entry);

            if (url.contains("/visitor_id")) {
                return text("{\"responseContext\":{\"visitorData\":\"visitor-of-"
                        + entry.clientName() + "-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx\"}}");
            }
            final String answer = playerAnswers.get(entry.clientName());
            if (answer == null) {
                throw new IllegalStateException("Nothing scripted for " + entry.clientName());
            }
            return text(answer);
        }

        private static Response text(final String body) {
            return new Response(200, "OK", Map.of("Content-Type", List.of("application/json")),
                    body, "https://www.youtube.com/");
        }

        List<Sent> accountPlayerRequests() {
            return sent.stream().filter(Sent::isAccountPlayer).toList();
        }

        List<Sent> mobilePlayerRequests() {
            return sent.stream().filter(s -> s.isPlayer() && !s.isAccountPlayer()).toList();
        }
    }

    private static class Account implements YoutubeAuthProvider {
        final AtomicInteger rejections = new AtomicInteger();
        Map<String, String> cookies = new LinkedHashMap<>(Map.of(
                "SAPISID", "sapisid-value", "__Secure-3PAPISID", "three-p", "SID", "sid"));

        @Override
        public Map<String, String> getCookies() {
            return cookies;
        }

        @Override
        public void onSessionRejected() {
            rejections.incrementAndGet();
        }
    }

    private static final String AGE_GATE = "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\","
            + "\"reason\":\"Sign in to confirm your age\"}}";

    private static String playable(final String formats) {
        return "{\"playabilityStatus\":{\"status\":\"OK\"},\"videoDetails\":{\"videoId\":\""
                + VIDEO_ID + "\"},\"streamingData\":{" + formats + "}}";
    }

    private static final String FORMATS_WITH_CHALLENGES = "\"formats\":[{\"itag\":18,\"url\":"
            + "\"https://x/videoplayback?n=nMuxed&c=WEB_CREATOR\"}],\"adaptiveFormats\":["
            + "{\"itag\":137,\"url\":\"https://x/videoplayback?n=nVideo&c=WEB_CREATOR\"},"
            + "{\"itag\":140,\"signatureCipher\":\"s=abcdef&sp=sig&url=https%3A%2F%2Fx%2Fvideo"
            + "playback%3Fn%3DnVideo\"}]";

    private ScriptedYoutube youtube;
    private Account account;
    private final AtomicInteger solverRuns = new AtomicInteger();
    private final List<JsonObject> solverInputs = new ArrayList<>();
    private boolean solverFails;

    private final YoutubeJavaScriptRuntime runtime = program -> {
        solverRuns.incrementAndGet();
        if (solverFails) {
            throw new IllegalStateException("out of memory");
        }
        final String marker = "JSON.stringify(jsc(";
        final int start = program.lastIndexOf(marker) + marker.length();
        final JsonObject input;
        try {
            input = JsonParser.object().from(program.substring(start, program.length() - 3));
        } catch (final Exception e) {
            throw new IllegalStateException(e);
        }
        solverInputs.add(input);
        final JsonArray responses = new JsonArray();
        final JsonArray requests = input.getArray("requests");
        for (int i = 0; i < requests.size(); i++) {
            final JsonObject data = new JsonObject();
            for (final Object challenge : requests.getObject(i).getArray("challenges")) {
                final String text = (String) challenge;
                if ("n".equals(requests.getObject(i).getString("type"))) {
                    data.put(text, "solved-" + text);
                } else {
                    final StringBuilder answer = new StringBuilder();
                    for (int index = text.length() - 1; index >= 0; index--) {
                        answer.append((char) index);
                    }
                    data.put(text, answer.toString());
                }
            }
            final JsonObject response = new JsonObject();
            response.put("type", "result");
            response.put("data", data);
            responses.add(response);
        }
        final JsonObject result = new JsonObject();
        result.put("type", "result");
        result.put("responses", responses);
        result.put("preprocessed_player", "preprocessed");
        return JsonWriter.string(result);
    };

    private static final long NOW = 1_791_000_000L;

    @BeforeEach
    void setUp() throws Exception {
        youtube = new ScriptedYoutube();
        account = new Account();
        NewPipe.init(youtube);
        YoutubeParsingHelper.resetClientVersion();
        YoutubeStreamHelper.clearVisitorDataCache();
        YoutubeStreamHelper.clearClientHealth();
        YoutubeRemoteConfig.reset();
        SignedRemoteConfig.installTestKey();
        // The existing cases exercise Studio specifically. Safari has its own cases below.
        SignedRemoteConfig.apply("{\"schemaVersion\":1,\"revision\":0,\"player\":"
                + "{\"accountChain\":[\"WEB_CREATOR\"]}}");
        YoutubeSafariHls.clearPlaybackFailures();
        YoutubeStreamHelper.setPoTokenProvider(null);
        YoutubeJavaScriptPlayerManager.clearAllCaches();
        YoutubeJavaScriptPlayerManager.setPreprocessedPlayerStore(null);
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(runtime);
        YoutubeAuth.setClocks(System::nanoTime, () -> NOW);
        YoutubeAuth.setProvider(account);
        for (final YoutubePlayerClient client : YoutubePlayerClient.DEFAULT_CHAIN) {
            youtube.playerAnswers.put(client.getClientName(), AGE_GATE);
        }
    }

    @AfterEach
    void tearDown() {
        YoutubeStreamHelper.setPoTokenProvider(null);
        YoutubeSafariHls.clearPlaybackFailures();
        YoutubeAuth.setProvider(null);
        YoutubeAuth.resetClocks();
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(null);
        YoutubeJavaScriptPlayerManager.clearAllCaches();
        YoutubeRemoteConfig.reset();
        SignedRemoteConfig.uninstallTestKey();
        YoutubeStreamHelper.clearClientHealth();
        YoutubeDiagnostics.setListener(null);
    }

    private PlayerResult fetch() throws Exception {
        return YoutubeStreamHelper.getPlayerResponse(ContentCountry.DEFAULT,
                Localization.DEFAULT, VIDEO_ID);
    }

    private Sent studioRequest() {
        final List<Sent> requests = youtube.accountPlayerRequests();
        assertEquals(1, requests.size());
        return requests.get(0);
    }

    // When the account is used

    @Test
    void signedInUserGetsTheStreamsOfYoutubeStudioAfterTheOthersRefused() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));

        final PlayerResult result = fetch();

        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.WEB_CREATOR, result.client());
        // The age restriction is the same for all the clients without an account, so only the
        // first was asked
        assertEquals(1, youtube.mobilePlayerRequests().size());
        assertEquals(1, youtube.watchPageRequests.size());
        assertEquals("WEB_CREATOR", studioRequest().clientName());
    }

    @Test
    void accountIsNotUsedWhenAnotherClientWorks() throws Exception {
        youtube.playerAnswers.put("VISIONOS", playable("\"adaptiveFormats\":[{\"itag\":137,"
                + "\"url\":\"https://x/videoplayback?c=VISIONOS\"}]"));

        final PlayerResult result = fetch();

        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
        assertTrue(youtube.watchPageRequests.isEmpty());
        assertTrue(youtube.accountPlayerRequests().isEmpty());
        assertEquals(0, solverRuns.get());
    }

    @Test
    void accountIsNotUsedWhenNobodyIsSignedIn() throws Exception {
        account.cookies = Map.of();

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertTrue(youtube.watchPageRequests.isEmpty());
        assertTrue(youtube.accountPlayerRequests().isEmpty());
    }

    @Test
    void accountIsNotUsedWithoutARuntime() throws Exception {
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(null);

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertTrue(youtube.watchPageRequests.isEmpty());
    }

    @Test
    void accountIsNotUsedForARefusalWhichAnAccountDoesNotChange() throws Exception {
        for (final YoutubePlayerClient client : YoutubePlayerClient.DEFAULT_CHAIN) {
            youtube.playerAnswers.put(client.getClientName(),
                    "{\"playabilityStatus\":{\"status\":\"UNPLAYABLE\","
                            + "\"reason\":\"The uploader has not made this video available in "
                            + "your country\"}}");
        }

        fetch();

        assertTrue(youtube.watchPageRequests.isEmpty());
    }

    @Test
    void botCheckPrivateVideoAndLoginRequiredAreAlsoTriedWithTheAccount() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));
        for (final String refusal : List.of(
                "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\",\"reason\":"
                        + "\"Sign in to confirm you're not a bot\"}}",
                "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\",\"reason\":"
                        + "\"This video is private\"}}",
                "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\",\"reason\":\"?\"}}")) {
            YoutubeStreamHelper.clearClientHealth();
            for (final YoutubePlayerClient client : YoutubePlayerClient.DEFAULT_CHAIN) {
                youtube.playerAnswers.put(client.getClientName(), refusal);
            }

            assertEquals(YoutubePlayerClient.WEB_CREATOR, fetch().client(), refusal);
        }
    }

    // The page of the video

    @Test
    void pageIsRequestedWithTheCookiesOfTheAccountButWithoutItsProof() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));

        fetch();

        final Sent page = youtube.watchPageRequests.get(0);
        assertTrue(page.url().startsWith("https://www.youtube.com/watch?v=" + VIDEO_ID));
        final String cookies = page.headers().get("Cookie").get(0);
        assertTrue(cookies.contains("SAPISID=sapisid-value"), cookies);
        assertTrue(cookies.contains("SOCS="), cookies);
        assertFalse(page.headers().containsKey("Authorization"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"status\":\"LOGIN_REQUIRED\",\"reason\":\"Sign in to confirm your age\"}",
            "{\"status\":\"LOGIN_REQUIRED\",\"reason\":\"This video may be inappropriate for some users\"}",
            "{\"status\":\"AGE_CHECK_REQUIRED\",\"reason\":\"Confirma tu edad\"}",
            "{\"status\":\"AGE_VERIFICATION_REQUIRED\"}"
    })
    void signedInAccountTriesStudioWhenTheWatchPageIsAgeRestricted(final String playability)
            throws Exception {
        youtube.watchPage = watchPage("user-session||", "0", true, playability);
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));

        final PlayerResult result = fetch();

        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.WEB_CREATOR, result.client());
        assertEquals("WEB_CREATOR", studioRequest().clientName());
        assertEquals(1, solverRuns.get());
        final JsonObject streamingData = result.playerResponse().getObject("streamingData");
        assertEquals(18, streamingData.getArray("formats").getObject(0).getInt("itag"));
        assertFalse(streamingData.has("adaptiveFormats"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"AGE_CHECK_REQUIRED", "AGE_VERIFICATION_REQUIRED"})
    void explicitAgeStatusOfAnonymousClientAlsoReachesStudio(final String status)
            throws Exception {
        for (final YoutubePlayerClient client : YoutubePlayerClient.DEFAULT_CHAIN) {
            youtube.playerAnswers.put(client.getClientName(),
                    "{\"playabilityStatus\":{\"status\":\"" + status + "\"}}");
        }
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));

        final PlayerResult result = fetch();

        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.WEB_CREATOR, result.client());
        assertEquals("WEB_CREATOR", studioRequest().clientName());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"status\":\"LOGIN_REQUIRED\",\"reason\":\"Sign in to confirm\",\"messages\":[\"This is a private video.\"]}",
            "{\"status\":\"UNPLAYABLE\",\"reason\":\"This video is not available in your country\"}",
            "{\"status\":\"UNPLAYABLE\",\"reason\":\"This video requires payment\"}",
            "{\"status\":\"UNPLAYABLE\",\"reason\":\"This video is only available to members\"}",
            "{\"status\":\"ERROR\",\"reason\":\"This account has been terminated\"}",
            "{\"status\":\"LOGIN_REQUIRED\",\"reason\":\"Sign in to confirm you're not a bot\"}"
    })
    void otherWatchPageRefusalsDoNotReachStudio(final String playability) throws Exception {
        youtube.watchPage = watchPage("user-session||", "0", true, playability);

        final PlayerResult result = fetch();

        assertNotNull(result.failure());
        assertEquals(1, youtube.watchPageRequests.size());
        assertTrue(youtube.accountPlayerRequests().isEmpty());
        assertTrue(youtube.studioPageRequests.isEmpty());
        assertEquals(0, solverRuns.get());
    }

    @Test
    void watchPageAgeRefusalIsKeptIfStudioAlsoFails() throws Exception {
        youtube.watchPage = watchPage("user-session||", "0", true,
                "{\"status\":\"AGE_VERIFICATION_REQUIRED\",\"reason\":\"Verify your age to watch this video\"}");
        youtube.playerAnswers.put("WEB_CREATOR", "{\"playabilityStatus\":{\"status\":\"UNPLAYABLE\","
                + "\"reason\":\"The page needs to be reloaded.\"}}");

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertEquals("Verify your age to watch this video", result.failure().getMessage());
        assertEquals("WEB_CREATOR", studioRequest().clientName());
    }

    @Test
    void pageWhichIsNotSignedInStopsTheAccountAndReportsTheSession() throws Exception {
        youtube.watchPage = watchPage(null, null, false, "{\"status\":\"LOGIN_REQUIRED\","
                + "\"reason\":\"Sign in to confirm your age\"}").replace(
                "var ytInitialPlayerResponse = {", "var ytInitialPlayerResponse = {"
                        + "\"responseContext\":{\"mainAppWebResponseContext\":"
                        + "{\"loggedOut\":true}},");

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertTrue(youtube.accountPlayerRequests().isEmpty());
        assertEquals(1, account.rejections.get());
    }

    @Test
    void pageWithoutAVisitorIsNotUsed() throws Exception {
        youtube.watchPage = "<html>no configuration here</html>";

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertTrue(youtube.accountPlayerRequests().isEmpty());
    }

    @Test
    void networkErrorOfThePageIsNotHidden() {
        youtube.watchPageError = new IOException("connection reset");

        assertThrows(IOException.class, this::fetch);
    }

    // The request of YouTube Studio, which is the one of yt-dlp

    @Test
    void requestHasTheSessionWhichThePageGave() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));

        fetch();

        final Map<String, List<String>> headers = studioRequest().headers();
        assertEquals(List.of("page-visitor"), headers.get("X-Goog-Visitor-Id"));
        assertEquals(List.of("0"), headers.get("X-Goog-AuthUser"));
        assertNull(headers.get("X-Goog-PageId"));
        assertEquals(List.of("true"), headers.get("X-Youtube-Bootstrap-Logged-In"));
        assertEquals(List.of("https://www.youtube.com"), headers.get("Origin"));
        assertEquals(List.of("https://www.youtube.com"), headers.get("X-Origin"));
        assertEquals(List.of("62"), headers.get("X-YouTube-Client-Name"));
        assertEquals(List.of(ClientsConstants.WEB_CREATOR_USER_AGENT),
                headers.get("User-Agent"));

        // The session of the user goes first in what is hashed, and the hashes end with _u
        assertEquals(List.of(YoutubeAuth.createAuthorization(account.cookies,
                "https://www.youtube.com", NOW, "user-session")), headers.get("Authorization"));
        assertTrue(headers.get("Authorization").get(0).startsWith(
                "SAPISIDHASH " + NOW + "_"), headers.get("Authorization").toString());
        assertTrue(headers.get("Authorization").get(0).contains("_u SAPISID3PHASH"));
    }

    @Test
    void cookiesAreThoseOfTheAccountWithThoseOfTheVisitorWhichThePageGave() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));
        account.cookies.put("YSC", "account-ysc");

        fetch();

        final String cookies = studioRequest().headers().get("Cookie").get(0);
        assertTrue(cookies.contains("SAPISID=sapisid-value"), cookies);
        assertTrue(cookies.contains("VISITOR_INFO1_LIVE=page-visitor-id"), cookies);
        // The account wins over the page
        assertTrue(cookies.contains("YSC=account-ysc"), cookies);
        assertFalse(cookies.contains("page-ysc"), cookies);
        // A cookie which the page removes is not sent
        assertFalse(cookies.contains("LOGIN_INFO"), cookies);
    }

    @Test
    void bodyIsTheContextOfTheClientAndTheSignatureTimestamp() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));

        fetch();

        final JsonObject body = studioRequest().body();
        final JsonObject client = body.getObject("context").getObject("client");
        assertEquals("WEB_CREATOR", client.getString("clientName"));
        assertEquals(ClientsConstants.WEB_CREATOR_USER_AGENT,
                client.getString("userAgent"));
        assertEquals("UTC", client.getString("timeZone"));
        // Keep session visitorData aligned across body, headers, and proof, with no extra user fields
        assertEquals("page-visitor", client.get("visitorData"));
        assertNull(body.getObject("context").get("user"));
        assertNull(body.getObject("context").get("thirdParty"));
        assertEquals(VIDEO_ID, body.getString("videoId"));
        assertTrue(body.getBoolean("contentCheckOk"));
        assertTrue(body.getBoolean("racyCheckOk"));
        assertEquals(20728, body.getObject("playbackContext").getObject("contentPlaybackContext")
                .getInt("signatureTimestamp"));
    }

    @Test
    void brandAccountIsTheOneOfThePage() throws Exception {
        youtube.watchPage = watchPage("brand-id||user-session", "1", true, OK);
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));

        fetch();

        final Map<String, List<String>> headers = studioRequest().headers();
        assertEquals(List.of("brand-id"), headers.get("X-Goog-PageId"));
        assertEquals(List.of("1"), headers.get("X-Goog-AuthUser"));
        assertEquals(List.of(YoutubeAuth.createAuthorization(account.cookies,
                "https://www.youtube.com", NOW, "user-session")), headers.get("Authorization"));
    }

    @Test
    void pageWithoutTheSessionOfTheUserGivesTheAuthorizationWithoutIt() throws Exception {
        youtube.watchPage = watchPage(null, null, true, OK);
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));

        fetch();

        final Map<String, List<String>> headers = studioRequest().headers();
        assertEquals(List.of(YoutubeAuth.createAuthorization(account.cookies,
                "https://www.youtube.com", NOW)), headers.get("Authorization"));
        assertNull(headers.get("X-Goog-AuthUser"));
    }

    @Test
    void signatureTimestampIsOmittedIfThePlayerCanNotBeRead() throws Exception {
        youtube.player = "nothing here";
        youtube.playerAnswers.put("WEB_CREATOR", playable("\"adaptiveFormats\":[{\"itag\":137,"
                + "\"url\":\"https://x/videoplayback?c=WEB_CREATOR\"}]"));

        fetch();

        assertNull(studioRequest().body().getObject("playbackContext")
                .getObject("contentPlaybackContext").get("signatureTimestamp"));
    }

    // The streams

    @Test
    void onlyTheChallengesOfTheStreamWhichIsOfferedAreSolved() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));

        fetch();

        // The streams which can't be played are dropped first, so they cost nothing
        assertEquals(1, solverRuns.get());
        final JsonArray requests = solverInputs.get(0).getArray("requests");
        assertEquals(1, requests.size());
        assertEquals(List.of("nMuxed"), requests.getObject(0).getArray("challenges"));
    }

    @Test
    void onlyTheMuxedStreamOfYoutubeStudioIsOffered() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));

        final PlayerResult result = fetch();

        final JsonObject streamingData = result.playerResponse().getObject("streamingData");
        assertEquals(1, streamingData.getArray("formats").size());
        // The others are refused without a proof of origin, as yt-dlp knows
        assertFalse(streamingData.has("adaptiveFormats"));
    }

    @Test
    void youtubeStudioWithoutAMuxedStreamIsNotUsable() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable("\"adaptiveFormats\":[{\"itag\":137,"
                + "\"url\":\"https://x/videoplayback?c=WEB_CREATOR\"}]"));

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
    }

    @Test
    void streamsWithoutAnUrlAreNotUsable() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable("\"adaptiveFormats\":[{\"itag\":137}]"));

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
    }

    @Test
    void refusalOfYoutubeStudioReturnsTheRefusalOfTheFirstChain() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", "{\"playabilityStatus\":{\"status\":\"UNPLAYABLE\","
                + "\"reason\":\"The page needs to be reloaded.\"}}");

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
    }

    @Test
    void failureToSolveTheChallengesReturnsTheRefusal() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));
        solverFails = true;

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
    }

    @Test
    void cpnIsGeneratedForTheClientWhichIsUsed() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));

        final PlayerResult result = fetch();

        assertEquals(16, result.cpn().length());
        assertEquals(result.cpn(), youtube.accountPlayerRequests().get(0).body().getString("cpn"));
    }



    private void installSessionProofProvider(final List<String> identifiers,
                                              final String returnedVisitor) {
        org.cleanpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
                .setPoTokenProvider(new PoTokenProvider() {
                    @Override
                    public PoTokenResult getWebClientPoToken(final String videoId) {
                        throw new AssertionError("Must not request anonymous proof for an account");
                    }

                    @Override
                    public PoTokenResult getWebClientPoToken(final String videoId,
                                                             final String visitorData,
                                                             final String identifier) {
                        assertEquals(VIDEO_ID, videoId);
                        assertEquals("page-visitor", visitorData);
                        identifiers.add(identifier);
                        return new PoTokenResult(returnedVisitor, "player-proof", "media-proof");
                    }
                });
    }

    @Test
    void studioProofUsesTheSignedInSessionAndTravelsWithTheResponse() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));
        final List<String> identifiers = new ArrayList<>();
        installSessionProofProvider(identifiers, "page-visitor");

        final PlayerResult result = fetch();

        assertNull(result.failure());
        assertEquals(List.of("user-session"), identifiers);
        final JsonObject body = youtube.accountPlayerRequests().get(0).body();
        assertEquals("page-visitor", body.getObject("context").getObject("client")
                .getString("visitorData"));
        assertEquals("player-proof", body.getObject("serviceIntegrityDimensions")
                .getString("poToken"));
        assertEquals("media-proof", result.playerResponse().getObject("streamingData")
                .getString(YoutubeStreamHelper.STREAMING_PO_TOKEN));
    }

    @Test
    void studioContentProofUsesVideoIdWhenEnabledByTheClient() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));
        youtube.studioPage = "<script>ytcfg.set({\"WEB_PLAYER_CONTEXT_CONFIGS\":{\"WEB\":"
                + "{\"serializedExperimentFlags\":\"html5_generate_content_po_token=true\"}}});"
                + "</script>";
        final List<String> identifiers = new ArrayList<>();
        installSessionProofProvider(identifiers, "page-visitor");

        assertNull(fetch().failure());
        assertEquals(List.of(VIDEO_ID), identifiers);
    }

    @Test
    void proofFromAnUnrelatedVisitorIsNotUsedForStudio() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));
        installSessionProofProvider(new ArrayList<>(), "anonymous-visitor");

        final PlayerResult result = fetch();

        assertNull(result.failure());
        assertFalse(youtube.accountPlayerRequests().get(0).body()
                .has("serviceIntegrityDimensions"));
        assertFalse(result.playerResponse().getObject("streamingData")
                .has(YoutubeStreamHelper.STREAMING_PO_TOKEN));
    }

    @Test
    void aBrokenProofProviderKeepsTheWorkingStudioFallback() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));
        YoutubeStreamHelper.setPoTokenProvider(new PoTokenProvider() {
            @Override
            public PoTokenResult getWebClientPoToken(final String videoId) {
                return null;
            }

            @Override
            public PoTokenResult getWebClientPoToken(final String videoId,
                                                     final String visitorData,
                                                     final String identifier) {
                throw new IllegalStateException("scripted provider failure");
            }
        });

        assertNull(fetch().failure());
        assertFalse(youtube.accountPlayerRequests().get(0).body()
                .has("serviceIntegrityDimensions"));
    }

    // Signed-in Safari and HLS

    private void enableSafari() {
        YoutubeRemoteConfig.reset();
        youtube.playerAnswers.put("WEB", playable("\"hlsManifestUrl\":"
                + "\"https://manifest.googlevideo.com/master/index.m3u8\""));
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));
    }

    private JsonObject prepareHls(final String url) throws Exception {
        final JsonObject data = new JsonObject();
        data.put("hlsManifestUrl", url);
        YoutubeSafariHls.prepare(VIDEO_ID, data, ClientsConstants.WEB_SAFARI_USER_AGENT,
                Localization.DEFAULT);
        return data;
    }

    @Test
    void safariIsTriedBeforeStudioAndExposesHlsQualities() throws Exception {
        enableSafari();
        final PlayerResult result = fetch();
        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.WEB_SAFARI, result.client());
        assertTrue(youtube.studioPageRequests.isEmpty());
        final List<VideoStream> videos = YoutubeSafariHls.getVideoStreams(
                result.playerResponse().getObject("streamingData"));
        assertEquals(1, videos.size());
        assertEquals("720p", videos.get(0).getResolution());
        assertFalse(videos.get(0).isVideoOnly());
        assertEquals("https://manifest.googlevideo.com/master/720.m3u8",
                videos.get(0).getContent());
        assertTrue(YoutubeSafariHls.isStream(videos.get(0)));
        final Sent sent = youtube.accountPlayerRequests().get(0);
        assertEquals("WEB", sent.clientName());
        assertEquals(List.of("1"), sent.headers().get("X-YouTube-Client-Name"));
        assertEquals(List.of(ClientsConstants.WEB_SAFARI_USER_AGENT),
                sent.headers().get("User-Agent"));
        assertNotNull(sent.headers().get("Authorization"));
        assertEquals("page-visitor", sent.body().getObject("context").getObject("client")
                .getString("visitorData"));
        assertFalse(youtube.hlsRequests.get(0).headers().containsKey("Cookie"));
        assertFalse(youtube.hlsRequests.get(0).headers().containsKey("Authorization"));
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 404, 500})
    void refusedSafariManifestFallsBackToStudio(final int status) throws Exception {
        enableSafari();
        youtube.hlsStatus = status;
        assertEquals(YoutubePlayerClient.WEB_CREATOR, fetch().client());
        assertEquals(2, youtube.accountPlayerRequests().size());
    }

    @Test
    void missingSafariHlsFallsBackToStudio() throws Exception {
        enableSafari();
        youtube.playerAnswers.put("WEB", playable(FORMATS_WITH_CHALLENGES));
        assertEquals(YoutubePlayerClient.WEB_CREATOR, fetch().client());
        assertTrue(youtube.hlsRequests.isEmpty());
    }

    @Test
    void safariAgeRefusalStillReachesStudio() throws Exception {
        enableSafari();
        youtube.playerAnswers.put("WEB", AGE_GATE);
        assertEquals(YoutubePlayerClient.WEB_CREATOR, fetch().client());
    }

    @Test
    void safariPlaybackFailureSkipsSafariOnlyForThatVideo() throws Exception {
        enableSafari();
        assertTrue(YoutubeSafariHls.reportPlaybackFailure(VIDEO_ID));
        assertFalse(YoutubeSafariHls.reportPlaybackFailure(VIDEO_ID));
        assertFalse(YoutubeSafariHls.hasPlaybackFailure("other-video"));
        assertEquals(YoutubePlayerClient.WEB_CREATOR, fetch().client());
        assertEquals(1, youtube.accountPlayerRequests().size());
        ServiceList.YouTube.onAccountChanged();
        assertFalse(YoutubeSafariHls.hasPlaybackFailure(VIDEO_ID));
    }

    @Test
    void relativeHlsDoesNotDecodeAnInheritedNValueTwice() throws Exception {
        final JsonObject data = prepareHls(
                "https://manifest.googlevideo.com/n/challenge/master/index.m3u8");
        assertEquals("https://manifest.googlevideo.com/n/solved-challenge/master/720.m3u8",
                YoutubeSafariHls.getVideoStreams(data).get(0).getContent());
        assertEquals(1, solverRuns.get());
    }

    @Test
    void separateHlsQueryChallengesAreDecoded() throws Exception {
        youtube.hlsBody = youtube.hlsBody.replace("720.m3u8", "720.m3u8?n=variant");
        final JsonObject data = prepareHls(
                "https://manifest.googlevideo.com/master/index.m3u8?n=master");
        assertEquals("https://manifest.googlevideo.com/master/720.m3u8?n=solved-variant",
                YoutubeSafariHls.getVideoStreams(data).get(0).getContent());
        assertEquals(2, solverRuns.get());
    }

    @Test
    void invalidRenditionDoesNotHideOtherQualities() throws Exception {
        youtube.hlsBody = youtube.hlsBody + youtube.hlsBody.substring(8)
                .replace("1280x720", "badxheight").replace("720.m3u8", "bad.m3u8");
        assertEquals(1, YoutubeSafariHls.getVideoStreams(prepareHls(
                "https://manifest.googlevideo.com/master/index.m3u8")).size());
    }

    @Test
    void externallySeparatedAudioIsNotOfferedAsCombinedVideo() {
        youtube.hlsBody = youtube.hlsBody.replace("#EXTM3U\n", "#EXTM3U\n"
                + "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"audio\",URI=\"audio.m3u8\"\n")
                .replace("BANDWIDTH=1200000,", "BANDWIDTH=1200000,AUDIO=\"audio\",");
        assertThrows(ParsingException.class, () -> prepareHls(
                "https://manifest.googlevideo.com/master/index.m3u8"));
    }

    @Test
    void protectedMasterIsNotOffered() {
        youtube.hlsBody = youtube.hlsBody.replace("#EXTM3U\n", "#EXTM3U\n"
                + "#EXT-X-SESSION-KEY:METHOD=SAMPLE-AES,URI=\"key\"\n");
        assertThrows(ParsingException.class, () -> prepareHls(
                "https://manifest.googlevideo.com/master/index.m3u8"));
    }

    @Test
    void frameRateIsKeptInTheQualityLabel() throws Exception {
        youtube.hlsBody = youtube.hlsBody.replace("BANDWIDTH=", "FRAME-RATE=59.94,BANDWIDTH=");
        assertEquals("720p60", YoutubeSafariHls.getVideoStreams(prepareHls(
                "https://manifest.googlevideo.com/master/index.m3u8"))
                .get(0).getResolution());
    }

    @Test
    void croppedAndUltrawideHlsDimensionsSnapToStandardTiers() throws Exception {
        youtube.hlsBody = "#EXTM3U\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=842x474,"
                + "CODECS=\"avc1.4d401e,mp4a.40.2\"\n474.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=500000,RESOLUTION=630x354,"
                + "CODECS=\"avc1.4d401e,mp4a.40.2\"\n354.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=854x354,"
                + "CODECS=\"avc1.4d401e,mp4a.40.2\"\nwide.m3u8\n";
        final List<VideoStream> streams = YoutubeSafariHls.getVideoStreams(prepareHls(
                "https://manifest.googlevideo.com/master/index.m3u8"));
        assertEquals(List.of("480p", "360p", "480p"),
                streams.stream().map(VideoStream::getResolution).toList());
    }

    // Switching it off

    @Test
    void remoteConfigCanSwitchTheAccountClientOff() throws Exception {
        SignedRemoteConfig.apply("{\"schemaVersion\":1,\"revision\":1,\"player\":"
                + "{\"accountChain\":[]}}");

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertTrue(youtube.watchPageRequests.isEmpty());
        assertTrue(youtube.accountPlayerRequests().isEmpty());
    }

    @Test
    void contextIsTheOneOfThePageOfYoutubeStudio() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));

        fetch();

        final Sent request = studioRequest();
        final JsonObject client = request.body().getObject("context").getObject("client");
        assertEquals("1.20990101.00.00", client.getString("clientVersion"));
        assertEquals(List.of("1.20990101.00.00"), request.headers().get("X-YouTube-Client-Version"));
        // The language of the extractor, not the one of the page
        assertEquals("en", client.getString("hl"));
        assertTrue(request.body().getObject("context").getObject("request").getBoolean("useSsl"));
        final Sent page = youtube.studioPageRequests.get(0);
        assertTrue(page.headers().get("Cookie").get(0).contains("SAPISID=sapisid-value"));
        assertEquals(List.of(ClientsConstants.WEB_CREATOR_USER_AGENT),
                page.headers().get("User-Agent"));
    }

    @Test
    void remoteConfigVersionIsUsedWhenThePageOfTheClientGivesNone() throws Exception {
        SignedRemoteConfig.apply("{\"schemaVersion\":1,\"revision\":1,\"player\":{\"clients\":"
                + "{\"WEB_CREATOR\":{\"clientVersion\":\"1.20270101.00.00\"}},"
                + "\"accountChain\":[\"WEB_CREATOR\"]}}");
        youtube.studioPage = "<html>no configuration</html>";
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));

        fetch();

        final Sent request = studioRequest();
        assertEquals("1.20270101.00.00", request.body().getObject("context").getObject("client")
                .getString("clientVersion"));
        assertEquals(List.of("1.20270101.00.00"), request.headers().get("X-YouTube-Client-Version"));
    }

    @Test
    void anonymousChainOfARemoteConfigNeverHasTheAccountClient() throws Exception {
        SignedRemoteConfig.apply("{\"schemaVersion\":1,\"revision\":1,\"player\":"
                + "{\"chain\":[\"WEB_CREATOR\",\"IOS\"]}}");

        assertEquals(List.of(YoutubePlayerClient.IOS), YoutubePlayerClient.getChain());
    }

    @Test
    void accountClientIsNotInTheAnonymousChain() {
        for (final YoutubePlayerClient client : YoutubePlayerClient.DEFAULT_CHAIN) {
            assertFalse(client.requiresAccount(), client.name());
        }
        assertEquals(List.of(YoutubePlayerClient.WEB_SAFARI, YoutubePlayerClient.WEB_CREATOR),
                YoutubePlayerClient.DEFAULT_ACCOUNT_CHAIN);
        assertTrue(YoutubePlayerClient.WEB_SAFARI.requiresAccount());
        assertTrue(YoutubePlayerClient.WEB_SAFARI.requiresJavaScript());
        assertTrue(YoutubePlayerClient.WEB_CREATOR.requiresAccount());
        assertTrue(YoutubePlayerClient.WEB_CREATOR.requiresJavaScript());
    }

    // Diagnostics

    @Test
    void diagnosticsTellWhatThePageAndTheClientSaid() throws Exception {
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));
        final List<String> lines = new ArrayList<>();
        YoutubeDiagnostics.setListener(lines::add);

        fetch();

        assertTrue(lines.stream().anyMatch(line -> line.startsWith(
                "The page of the video says OK to the account; signed in: true, session of the "
                        + "user: true, brand account: false, session index: 0")),
                lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("WEB_CREATOR: OK")),
                lines.toString());
    }

    @Test
    void diagnosticsNeverTellAnythingOfTheAccount() throws Exception {
        youtube.watchPage = watchPage("brand-id||user-session", "1", true, OK);
        youtube.playerAnswers.put("WEB_CREATOR", playable(FORMATS_WITH_CHALLENGES));
        final List<String> lines = new ArrayList<>();
        YoutubeDiagnostics.setListener(lines::add);

        fetch();

        final String all = String.join("\n", lines);
        for (final String secret : List.of("sapisid-value", "three-p", "brand-id", "user-session",
                "page-visitor", "SAPISIDHASH")) {
            assertFalse(all.contains(secret), secret + " in " + all);
        }
    }

    @Test
    void diagnosticsSayWhyTheAccountIsNotUsed() throws Exception {
        account.cookies = Map.of();
        final List<String> lines = new ArrayList<>();
        YoutubeDiagnostics.setListener(lines::add);

        fetch();

        assertTrue(lines.contains("The clients with an account are not asked: nobody is signed "
                + "in"), lines.toString());
    }
}
