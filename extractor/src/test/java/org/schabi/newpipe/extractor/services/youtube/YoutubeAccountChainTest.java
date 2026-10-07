package org.schabi.newpipe.extractor.services.youtube;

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
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.services.youtube.YoutubeStreamHelper.PlayerResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The clients which take an account, which are asked for a signed in user once the others refused
 * a video, with a scripted YouTube.
 */
class YoutubeAccountChainTest {

    private static final String VIDEO_ID = "abcdefghijk";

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

        @Override
        public Response execute(final Request request) {
            final String url = request.url();
            if (url.contains("iframe_api")) {
                return text("var a = \"https:\\/\\/www.youtube.com\\/s\\/player\\/abcd1234\\/w.js\"");
            }
            if (url.contains("base.js")) {
                return text("var x = {signatureTimestamp:20728};");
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
            + "\"https://x/videoplayback?n=nMuxed&c=WEB_EMBEDDED_PLAYER\"}],\"adaptiveFormats\":["
            + "{\"itag\":137,\"url\":\"https://x/videoplayback?n=nVideo&c=WEB_EMBEDDED_PLAYER\"},"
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

    @BeforeEach
    void setUp() {
        youtube = new ScriptedYoutube();
        account = new Account();
        NewPipe.init(youtube);
        YoutubeParsingHelper.resetClientVersion();
        YoutubeStreamHelper.clearVisitorDataCache();
        YoutubeStreamHelper.clearClientHealth();
        YoutubeRemoteConfig.reset();
        YoutubeJavaScriptPlayerManager.clearAllCaches();
        YoutubeJavaScriptPlayerManager.setPreprocessedPlayerStore(null);
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(runtime);
        YoutubeAuth.resetClocks();
        YoutubeAuth.setProvider(account);
        for (final YoutubePlayerClient client : YoutubePlayerClient.DEFAULT_CHAIN) {
            youtube.playerAnswers.put(client.getClientName(), AGE_GATE);
        }
    }

    @AfterEach
    void tearDown() {
        YoutubeAuth.setProvider(null);
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(null);
        YoutubeJavaScriptPlayerManager.clearAllCaches();
        YoutubeRemoteConfig.reset();
        YoutubeStreamHelper.clearClientHealth();
    }

    private PlayerResult fetch() throws Exception {
        return YoutubeStreamHelper.getPlayerResponse(ContentCountry.DEFAULT,
                Localization.DEFAULT, VIDEO_ID);
    }

    // When the account is used

    @Test
    void signedInUserGetsTheEmbeddedPlayerAfterTheOthersRefused() throws Exception {
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));

        final PlayerResult result = fetch();

        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.WEB_EMBEDDED, result.client());
        // The age restriction is the same for all the clients without an account, so only the
        // first was asked
        assertEquals(1, youtube.mobilePlayerRequests().size());
        assertEquals(1, youtube.accountPlayerRequests().size());
    }

    @Test
    void accountClientIsNotAskedWhenAnotherClientWorks() throws Exception {
        youtube.playerAnswers.put("VISIONOS", playable("\"adaptiveFormats\":[{\"itag\":137,"
                + "\"url\":\"https://x/videoplayback?c=VISIONOS\"}]"));

        final PlayerResult result = fetch();

        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
        assertTrue(youtube.accountPlayerRequests().isEmpty());
        assertEquals(0, solverRuns.get());
    }

    @Test
    void accountClientsAreNotAskedWhenNobodyIsSignedIn() throws Exception {
        account.cookies = Map.of();

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertTrue(youtube.accountPlayerRequests().isEmpty());
    }

    @Test
    void accountClientsAreNotAskedWithoutARuntime() throws Exception {
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(null);

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertTrue(youtube.accountPlayerRequests().isEmpty());
    }

    @Test
    void accountClientsAreNotAskedForARefusalWhichAnAccountDoesNotChange() throws Exception {
        for (final YoutubePlayerClient client : YoutubePlayerClient.DEFAULT_CHAIN) {
            youtube.playerAnswers.put(client.getClientName(),
                    "{\"playabilityStatus\":{\"status\":\"UNPLAYABLE\","
                            + "\"reason\":\"The uploader has not made this video available in "
                            + "your country\"}}");
        }

        final PlayerResult result = fetch();

        assertNotNull(result.failure());
        assertTrue(youtube.accountPlayerRequests().isEmpty());
    }

    @Test
    void botCheckAndPrivateVideoAreAlsoTriedWithTheAccount() throws Exception {
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));

        for (final String refusal : List.of(
                "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\","
                        + "\"reason\":\"Sign in to confirm you're not a bot\"}}",
                "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\",\"reason\":\"Sign in\","
                        + "\"messages\":[\"This is a private video.\"]}}")) {
            youtube.sent.clear();
            YoutubeStreamHelper.clearVisitorDataCache();
            YoutubeStreamHelper.clearClientHealth();
            for (final YoutubePlayerClient client : YoutubePlayerClient.DEFAULT_CHAIN) {
                youtube.playerAnswers.put(client.getClientName(), refusal);
            }

            assertEquals(YoutubePlayerClient.WEB_EMBEDDED, fetch().client(), refusal);
        }
    }

    @Test
    void genericLoginRequiredIsAlsoTriedWithTheAccount() throws Exception {
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));
        for (final YoutubePlayerClient client : YoutubePlayerClient.DEFAULT_CHAIN) {
            youtube.playerAnswers.put(client.getClientName(),
                    "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\",\"reason\":\"?\"}}");
        }

        assertEquals(YoutubePlayerClient.WEB_EMBEDDED, fetch().client());
    }

    // What is requested

    @Test
    void requestIsTheOneOfTheWebsiteWithTheAccount() throws Exception {
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));

        fetch();

        final Sent request = youtube.accountPlayerRequests().get(0);
        assertEquals("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", request.url());
        final Map<String, List<String>> headers = request.headers();
        assertTrue(headers.get("Authorization").get(0).startsWith("SAPISIDHASH "));
        assertTrue(headers.get("Cookie").get(0).contains("SAPISID=sapisid-value"));
        assertTrue(headers.get("Cookie").get(0).contains("SOCS="));
        assertEquals(List.of("https://www.youtube.com"), headers.get("Origin"));
        assertEquals(List.of("56"), headers.get("X-YouTube-Client-Name"));
        assertEquals(List.of("2.20260708.00.00"), headers.get("X-YouTube-Client-Version"));
        assertEquals(List.of("visitor-of-WEB_EMBEDDED_PLAYER-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"
                + "xxxxxxxx"), headers.get("X-Goog-Visitor-Id"));
        // The user agent is the one of the application, as for the website
        assertFalse(headers.containsKey("User-Agent"));
    }

    @Test
    void embeddedBodyHasTheContextOfAnEmbeddedPlayerAndTheSignatureTimestamp() throws Exception {
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));

        fetch();

        final JsonObject body = youtube.accountPlayerRequests().get(0).body();
        final JsonObject client = body.getObject("context").getObject("client");
        assertEquals("WEB_EMBEDDED_PLAYER", client.getString("clientName"));
        assertEquals("2.20260708.00.00", client.getString("clientVersion"));
        assertTrue(client.getString("visitorData").startsWith("visitor-of-"));
        assertEquals("https://www.reddit.com/",
                body.getObject("context").getObject("thirdParty").getString("embedUrl"));
        assertEquals(VIDEO_ID, body.getString("videoId"));
        assertTrue(body.getBoolean("contentCheckOk"));
        assertTrue(body.getBoolean("racyCheckOk"));
        final JsonObject playback = body.getObject("playbackContext")
                .getObject("contentPlaybackContext");
        assertEquals("HTML5_PREF_WANTS", playback.getString("html5Preference"));
        assertEquals(20728, playback.getInt("signatureTimestamp"));
    }

    @Test
    void tvClientSendsItsUserAgentInTheHeadersAndInTheContext() throws Exception {
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", AGE_GATE);
        youtube.playerAnswers.put("TVHTML5", playable(FORMATS_WITH_CHALLENGES));

        final PlayerResult result = fetch();

        assertEquals(YoutubePlayerClient.TV_DOWNGRADED, result.client());
        final Sent request = youtube.accountPlayerRequests().get(1);
        assertEquals(List.of("Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"),
                request.headers().get("User-Agent"));
        assertEquals("Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version", request.body()
                .getObject("context").getObject("client").getString("userAgent"));
        assertEquals("5.20260707", request.body().getObject("context").getObject("client")
                .getString("clientVersion"));
        assertEquals(List.of("7"), request.headers().get("X-YouTube-Client-Name"));
        assertFalse(request.body().getObject("context").has("thirdParty"));
    }

    @Test
    void brandAccountIsSentToo() throws Exception {
        final Account brand = new Account() {
            @Override
            public String getOnBehalfOfUser() {
                return "1234567890";
            }
        };
        YoutubeAuth.setProvider(brand);
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));

        fetch();

        final Sent request = youtube.accountPlayerRequests().get(0);
        assertEquals(List.of("1234567890"), request.headers().get("X-Goog-PageId"));
        assertEquals("1234567890", request.body().getObject("context").getObject("user")
                .getString("onBehalfOfUser"));
    }

    @Test
    void signatureTimestampIsOmittedIfThePlayerCanNotBeRead() throws Exception {
        final Downloader failing = new Downloader() {
            @Override
            public Response execute(final Request request) {
                if (request.url().contains("iframe_api") || request.url().contains("base.js")
                        || request.url().contains("/embed/")) {
                    throw new IllegalStateException("offline");
                }
                return youtube.execute(request);
            }
        };
        NewPipe.init(failing);
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable("\"formats\":[{\"itag\":18,"
                + "\"url\":\"https://x/videoplayback?c=WEB_EMBEDDED_PLAYER\"}]"));

        final PlayerResult result = fetch();

        assertEquals(YoutubePlayerClient.WEB_EMBEDDED, result.client());
        assertFalse(youtube.accountPlayerRequests().get(0).body().getObject("playbackContext")
                .getObject("contentPlaybackContext").has("signatureTimestamp"));
    }

    // The streams

    @Test
    void challengesOfAllTheStreamsAreSolvedWithOneRun() throws Exception {
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));

        fetch();

        assertEquals(1, solverRuns.get());
        final JsonArray requests = solverInputs.get(0).getArray("requests");
        assertEquals(List.of("nMuxed", "nVideo"), requests.getObject(0).getArray("challenges"));
        assertEquals(1, requests.getObject(1).getArray("challenges").size());
    }

    @Test
    void muxedFormatsOfTheEmbeddedPlayerAreKept() throws Exception {
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));

        final PlayerResult result = fetch();

        assertEquals(1, result.playerResponse().getObject("streamingData")
                .getArray("formats").size());
    }

    @Test
    void cpnIsGeneratedForTheClientWhichIsUsed() throws Exception {
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));

        final PlayerResult result = fetch();

        assertEquals(16, result.cpn().length());
        assertEquals(result.cpn(), youtube.accountPlayerRequests().get(0).body().getString("cpn"));
    }

    // When they fail

    @Test
    void nextAccountClientIsAskedWhenTheFirstIsRefused() throws Exception {
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", AGE_GATE);
        youtube.playerAnswers.put("TVHTML5", playable(FORMATS_WITH_CHALLENGES));

        assertEquals(YoutubePlayerClient.TV_DOWNGRADED, fetch().client());
        assertEquals(2, youtube.accountPlayerRequests().size());
    }

    @Test
    void streamsWithoutAnUrlAreNotUsable() throws Exception {
        // What YouTube serves when it only offers its newer protocol
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable("\"adaptiveFormats\":["
                + "{\"itag\":137,\"mimeType\":\"video/mp4\"}]"));
        youtube.playerAnswers.put("TVHTML5", playable(FORMATS_WITH_CHALLENGES));

        assertEquals(YoutubePlayerClient.TV_DOWNGRADED, fetch().client());
        assertEquals(1, solverRuns.get());
    }

    @Test
    void refusalOfTheFirstChainIsReturnedWhenTheAccountClientsFailToo() throws Exception {
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", AGE_GATE);
        youtube.playerAnswers.put("TVHTML5", AGE_GATE);

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
        assertEquals(2, youtube.accountPlayerRequests().size());
    }

    @Test
    void failureToSolveTheChallengesMakesTheNextClientBeAsked() throws Exception {
        solverFails = true;
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));
        youtube.playerAnswers.put("TVHTML5", playable("\"adaptiveFormats\":[{\"itag\":137,"
                + "\"url\":\"https://x/videoplayback?c=TVHTML5\"}]"));

        final PlayerResult result = fetch();

        // The first one's streams could not be solved, and the second one's have no challenge
        assertEquals(YoutubePlayerClient.TV_DOWNGRADED, result.client());
    }

    @Test
    void failureToSolveAnythingReturnsTheRefusal() throws Exception {
        solverFails = true;
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));
        youtube.playerAnswers.put("TVHTML5", playable(FORMATS_WITH_CHALLENGES));

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
    }

    @Test
    void networkErrorOfTheAccountRequestIsNotHidden() {
        youtube.playerAnswers.remove("WEB_EMBEDDED_PLAYER");
        final Downloader offline = new Downloader() {
            @Override
            public Response execute(final Request request) throws IOException {
                if (request.url().startsWith("https://www.youtube.com/youtubei/v1/player")) {
                    throw new IOException("offline");
                }
                return youtube.execute(request);
            }
        };
        NewPipe.init(offline);

        assertThrows(IOException.class, this::fetch);
    }

    @Test
    void sessionWhichYouTubeRefusesIsReported() throws Exception {
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER",
                "{\"responseContext\":{\"mainAppWebResponseContext\":{\"loggedOut\":true}},"
                        + "\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\",\"reason\":"
                        + "\"Sign in to confirm your age\"}}");
        youtube.playerAnswers.put("TVHTML5", AGE_GATE);

        fetch();

        assertEquals(1, account.rejections.get());
    }

    // Switching them off

    @Test
    void remoteConfigCanSwitchTheAccountClientsOff() throws Exception {
        YoutubeRemoteConfig.apply("{\"schemaVersion\":1,\"revision\":1,\"player\":"
                + "{\"accountChain\":[]}}");

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertTrue(youtube.accountPlayerRequests().isEmpty());
    }

    @Test
    void remoteConfigCanChooseWhichAccountClientIsUsed() throws Exception {
        YoutubeRemoteConfig.apply("{\"schemaVersion\":1,\"revision\":1,\"player\":"
                + "{\"accountChain\":[\"TVHTML5\"]}}");
        youtube.playerAnswers.put("TVHTML5", playable(FORMATS_WITH_CHALLENGES));

        assertEquals(YoutubePlayerClient.TV_DOWNGRADED, fetch().client());
        assertEquals(1, youtube.accountPlayerRequests().size());
    }

    @Test
    void remoteConfigVersionOfAnAccountClientIsSent() throws Exception {
        YoutubeRemoteConfig.apply("{\"schemaVersion\":1,\"revision\":1,\"player\":{\"clients\":"
                + "{\"WEB_EMBEDDED_PLAYER\":{\"clientVersion\":\"2.20270101.00.00\"}}}}");
        youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));

        fetch();

        assertEquals("2.20270101.00.00", youtube.accountPlayerRequests().get(0).body()
                .getObject("context").getObject("client").getString("clientVersion"));
    }

    @Test
    void anonymousChainOfARemoteConfigNeverHasTheAccountClients() throws Exception {
        YoutubeRemoteConfig.apply("{\"schemaVersion\":1,\"revision\":1,\"player\":"
                + "{\"chain\":[\"TVHTML5\",\"IOS\"]}}");

        assertEquals(List.of(YoutubePlayerClient.IOS), YoutubePlayerClient.getChain());
    }

    @Test
    void accountClientsAreNotInTheAnonymousChain() {
        for (final YoutubePlayerClient client : YoutubePlayerClient.DEFAULT_CHAIN) {
            assertFalse(client.requiresAccount(), client.name());
        }
        for (final YoutubePlayerClient client : YoutubePlayerClient.DEFAULT_ACCOUNT_CHAIN) {
            assertTrue(client.requiresAccount(), client.name());
            assertTrue(client.requiresJavaScript(), client.name());
        }
    }

    // Diagnostics

    @Test
    void diagnosticsTellWhatEachClientAnswered() throws Exception {
        final List<String> lines = new ArrayList<>();
        YoutubeDiagnostics.setListener(lines::add);
        try {
            youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));

            fetch();

            assertTrue(lines.contains("VISIONOS: LOGIN_REQUIRED (Sign in to confirm your age), "
                    + "0 formats and 0 adaptive ones (0 with a URL, 0 with a cipher, 0 with DRM)"
                    + ", refused for the video: AgeRestrictedContentException"), lines.toString());
            assertTrue(lines.contains("WEB_EMBEDDED_PLAYER: OK, 1 formats and 2 adaptive ones "
                    + "(2 with a URL, 1 with a cipher, 0 with DRM), usable"), lines.toString());
            assertTrue(lines.stream().anyMatch(line -> line.startsWith("Solved 2 n challenges and "
                    + "1 signature lengths for the player abcd1234 in ")), lines.toString());
        } finally {
            YoutubeDiagnostics.setListener(null);
        }
    }

    @Test
    void diagnosticsNeverTellAnythingOfTheAccount() throws Exception {
        final List<String> lines = new ArrayList<>();
        YoutubeDiagnostics.setListener(lines::add);
        try {
            account.cookies.put("LOGIN_INFO", "very-secret-login-info");
            youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", AGE_GATE);
            youtube.playerAnswers.put("TVHTML5", playable(FORMATS_WITH_CHALLENGES));

            fetch();

            final String everything = String.join("\n", lines);
            assertFalse(lines.isEmpty());
            for (final String secret : List.of("sapisid-value", "three-p", "very-secret",
                    "SAPISIDHASH", "Authorization", "visitor-of")) {
                assertFalse(everything.contains(secret), secret + " in " + everything);
            }
        } finally {
            YoutubeDiagnostics.setListener(null);
        }
    }

    @Test
    void diagnosticsSayWhyTheAccountClientsAreNotAsked() throws Exception {
        final List<String> lines = new ArrayList<>();
        YoutubeDiagnostics.setListener(lines::add);
        try {
            account.cookies = Map.of();
            fetch();
            YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(null);
            account.cookies = new LinkedHashMap<>(Map.of("SAPISID", "x"));
            fetch();

            assertTrue(lines.contains("The clients with an account are not asked: nobody is "
                    + "signed in"), lines.toString());
            assertTrue(lines.contains("The clients with an account are not asked: there is no "
                    + "JavaScript runtime"), lines.toString());
        } finally {
            YoutubeDiagnostics.setListener(null);
        }
    }

    @Test
    void listenerWhichFailsDoesNotBreakTheExtraction() throws Exception {
        YoutubeDiagnostics.setListener(line -> {
            throw new IllegalStateException("broken listener");
        });
        try {
            youtube.playerAnswers.put("WEB_EMBEDDED_PLAYER", playable(FORMATS_WITH_CHALLENGES));

            assertEquals(YoutubePlayerClient.WEB_EMBEDDED, fetch().client());
        } finally {
            YoutubeDiagnostics.setListener(null);
        }
    }

    @Test
    void nothingIsBuiltWithoutAListener() throws Exception {
        final AtomicInteger built = new AtomicInteger();

        YoutubeDiagnostics.log(() -> {
            built.incrementAndGet();
            return "x";
        });

        assertEquals(0, built.get());
    }
}
