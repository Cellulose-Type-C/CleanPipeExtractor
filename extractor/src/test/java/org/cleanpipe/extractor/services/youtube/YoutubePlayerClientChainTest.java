package org.cleanpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.cleanpipe.extractor.NewPipe;
import org.cleanpipe.extractor.downloader.Downloader;
import org.cleanpipe.extractor.downloader.Request;
import org.cleanpipe.extractor.downloader.Response;
import org.cleanpipe.extractor.exceptions.AgeRestrictedContentException;
import org.cleanpipe.extractor.exceptions.ContentNotAvailableException;
import org.cleanpipe.extractor.exceptions.GeographicRestrictionException;
import org.cleanpipe.extractor.exceptions.PrivateContentException;
import org.cleanpipe.extractor.exceptions.ReCaptchaException;
import org.cleanpipe.extractor.exceptions.SignInConfirmNotBotException;
import org.cleanpipe.extractor.localization.ContentCountry;
import org.cleanpipe.extractor.localization.Localization;
import org.cleanpipe.extractor.services.youtube.YoutubeStreamHelper.PlayerResult;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tests the order in which the clients of the chain are tried, and when the next one is tried,
 * without network access: a scripted {@link Downloader} plays the role of YouTube.
 */
class YoutubePlayerClientChainTest {

    private static final String VIDEO_ID = "abcdefghijk";
    private static final List<YoutubePlayerClient> CHAIN = YoutubePlayerClient.DEFAULT_CHAIN;

    private ScriptedYoutube youtube;
    private YoutubePlayerClientHealth health;

    /** A downloader which answers the requests of the player chain the way YouTube would. */
    private static final class ScriptedYoutube extends Downloader {
        final Map<String, String> playerResponses = new HashMap<>();
        final Map<String, IOException> playerFailures = new HashMap<>();
        final Map<String, ReCaptchaException> playerCaptchas = new HashMap<>();
        /** How many times a client's player request fails with a transient error, first. */
        final Map<String, Integer> transientFailuresLeft = new HashMap<>();
        /** How many times a client's player request is answered with HTTP 503, first. */
        final Map<String, Integer> serverErrorsLeft = new HashMap<>();
        /** The clients which were asked for a player response, in order. */
        final List<String> playerRequests = new ArrayList<>();
        /** The language of each of the player requests, in order. */
        final List<String> playerRequestLanguages = new ArrayList<>();
        /** The {@code User-Agent} of each of the player requests, in order. */
        final List<String> playerUserAgents = new ArrayList<>();
        /** The client version of each of the player requests, in order. */
        final List<String> playerClientVersions = new ArrayList<>();
        int visitorRequests;
        /** The client of each of the visitorData requests, in order. */
        final List<String> visitorRequestClients = new ArrayList<>();

        @Override
        public Response execute(final Request request) throws IOException, ReCaptchaException {
            final JsonObject body;
            try {
                body = JsonParser.object().from(new String(request.dataToSend(),
                        StandardCharsets.UTF_8));
            } catch (final Exception e) {
                throw new IOException(e);
            }
            final String clientName = body.getObject("context").getObject("client")
                    .getString("clientName");

            if (request.url().contains("/visitor_id")) {
                visitorRequests++;
                visitorRequestClients.add(clientName);
                return json("{\"responseContext\":{\"visitorData\":\"visitor-of-" + clientName
                        + "-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx\"}}");
            }

            final String language = body.getObject("context").getObject("client")
                    .getString("hl");
            playerRequests.add(clientName);
            playerRequestLanguages.add(language);
            playerUserAgents.add(request.headers().getOrDefault("User-Agent", List.of("")).get(0));
            playerClientVersions.add(body.getObject("context").getObject("client")
                    .getString("clientVersion"));
            if (playerFailures.containsKey(clientName + "|" + language)) {
                throw playerFailures.get(clientName + "|" + language);
            }
            if (playerFailures.containsKey(clientName)) {
                throw playerFailures.get(clientName);
            }
            if (playerCaptchas.containsKey(clientName)) {
                throw playerCaptchas.get(clientName);
            }
            if (transientFailuresLeft.merge(clientName, -1, Integer::sum) >= 0) {
                throw new SocketTimeoutException("Read timed out");
            }
            if (serverErrorsLeft.merge(clientName, -1, Integer::sum) >= 0) {
                return new Response(503, "Service Unavailable", Map.of(), "overloaded",
                        "https://youtubei.googleapis.com/youtubei/v1/player");
            }
            // A response can be given for one language only, with the key "CLIENT|localization code"
            final String response = playerResponses.getOrDefault(clientName + "|" + language,
                    playerResponses.get(clientName));
            if (response == null) {
                throw new IOException("Nothing scripted for " + clientName);
            }
            return json(response);
        }

        private static Response json(final String body) {
            return new Response(200, "OK", Map.of("Content-Type", List.of("application/json")),
                    body, "https://youtubei.googleapis.com/youtubei/v1/player");
        }
    }

    @BeforeEach
    void setUp() {
        youtube = new ScriptedYoutube();
        NewPipe.init(youtube);
        YoutubeStreamHelper.clearVisitorDataCache();
        YoutubeStreamHelper.clearClientHealth();
        YoutubeRemoteConfig.reset();
        SignedRemoteConfig.installTestKey();
        health = new YoutubePlayerClientHealth(1, Duration.ofMinutes(10),
                new AtomicLong()::get);
    }

    // The responses YouTube gives

    private static String ok() {
        return ok(VIDEO_ID);
    }

    private static String ok(final String videoId) {
        return "{\"playabilityStatus\":{\"status\":\"OK\"},"
                + "\"videoDetails\":{\"videoId\":\"" + videoId + "\"},"
                + "\"streamingData\":{\"formats\":[{\"itag\":18}],"
                + "\"adaptiveFormats\":[{\"itag\":137},{\"itag\":140}]}}";
    }

    private static String refusal(final String status, final String reason) {
        return "{\"playabilityStatus\":{\"status\":\"" + status + "\",\"reason\":\"" + reason
                + "\"}}";
    }

    private static String botCheck() {
        return refusal("LOGIN_REQUIRED", "Sign in to confirm you're not a bot");
    }

    private PlayerResult fetch() throws Exception {
        return fetch(Localization.DEFAULT);
    }

    private PlayerResult fetch(final Localization localization) throws Exception {
        return YoutubeStreamHelper.getPlayerResponse(CHAIN, health, ContentCountry.DEFAULT,
                localization, VIDEO_ID);
    }

    private void scriptAll(final String response) {
        for (final YoutubePlayerClient client : CHAIN) {
            youtube.playerResponses.put(client.getClientName(), response);
        }
    }

    // Order and fallback

    @Test
    void firstClientIsUsedWhenItWorks() throws Exception {
        scriptAll(ok());

        final PlayerResult result = fetch();

        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
        assertEquals(List.of("VISIONOS"), youtube.playerRequests);
        assertEquals(16, result.cpn().length());
    }

    @Test
    void botCheckFallsBackToTheNextClient() throws Exception {
        scriptAll(ok());
        youtube.playerResponses.put("VISIONOS", botCheck());

        final PlayerResult result = fetch();

        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.IOS, result.client());
        assertEquals(List.of("VISIONOS", "IOS"), youtube.playerRequests);
    }

    @Test
    void eachClientGetsItsOwnNonce() throws Exception {
        scriptAll(ok());
        youtube.playerResponses.put("VISIONOS", botCheck());

        final PlayerResult result = fetch();

        // The nonce returned is the one sent to the client which is used
        assertEquals(16, result.cpn().length());
        assertEquals(YoutubePlayerClient.IOS, result.client());
    }

    @Test
    void genericRefusalOfOneClientFallsBack() throws Exception {
        scriptAll(ok());
        youtube.playerResponses.put("VISIONOS", refusal("UNPLAYABLE",
                "The page needs to be reloaded."));

        assertEquals(YoutubePlayerClient.IOS, fetch().client());
    }

    @Test
    void responseAboutAnotherVideoFallsBack() throws Exception {
        scriptAll(ok());
        youtube.playerResponses.put("VISIONOS", ok("zzzzzzzzzzz"));

        final PlayerResult result = fetch();

        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.IOS, result.client());
    }

    @Test
    void responseWithoutStreamsFallsBack() throws Exception {
        scriptAll(ok());
        youtube.playerResponses.put("VISIONOS", "{\"playabilityStatus\":{\"status\":\"OK\"},"
                + "\"videoDetails\":{\"videoId\":\"" + VIDEO_ID + "\"},\"streamingData\":{}}");

        assertEquals(YoutubePlayerClient.IOS, fetch().client());
    }

    @Test
    void liveStreamWithoutHlsManifestFallsBackToAClientWithOne() throws Exception {
        final String live = "{\"playabilityStatus\":{\"status\":\"OK\"},"
                + "\"videoDetails\":{\"videoId\":\"" + VIDEO_ID + "\",\"isLive\":true},"
                + "\"streamingData\":{\"adaptiveFormats\":[{\"itag\":137}]%s}}";
        scriptAll(String.format(live, ""));
        youtube.playerResponses.put("IOS", String.format(live,
                ",\"hlsManifestUrl\":\"https://manifest.googlevideo.com/api/manifest/hls\""));

        final PlayerResult result = fetch();

        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.IOS, result.client());
    }

    @Test
    void liveStreamWithAnHlsManifestIsAccepted() throws Exception {
        scriptAll("{\"playabilityStatus\":{\"status\":\"OK\"},"
                + "\"videoDetails\":{\"videoId\":\"" + VIDEO_ID + "\",\"isLive\":true},"
                + "\"streamingData\":{\"hlsManifestUrl\":\"https://manifest.googlevideo.com/x\"}}");

        final PlayerResult result = fetch();

        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
    }

    @Test
    void muxedFormatsOfAClientWhichCannotServeThemAreDropped() throws Exception {
        youtube.playerResponses.put("VISIONOS", botCheck());
        youtube.playerResponses.put("IOS", refusal("UNPLAYABLE", "The page needs to be reloaded."));
        youtube.playerResponses.put("ANDROID_VR", ok());

        final PlayerResult result = fetch();

        assertEquals(YoutubePlayerClient.ANDROID_VR, result.client());
        final JsonObject streamingData = result.playerResponse().getObject("streamingData");
        assertFalse(streamingData.has("formats"));
        assertEquals(2, streamingData.getArray("adaptiveFormats").size());
    }

    @Test
    void muxedFormatsOfOtherClientsAreKept() throws Exception {
        scriptAll(ok());

        assertEquals(1, fetch().playerResponse().getObject("streamingData")
                .getArray("formats").size());
    }

    // Refusals which come from the video

    @Test
    void ageRestrictionIsReturnedAtOnce() throws Exception {
        scriptAll(refusal("LOGIN_REQUIRED", "Sign in to confirm your age"));

        final PlayerResult result = fetch();

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
        assertEquals(List.of("VISIONOS"), youtube.playerRequests);
    }

    @Test
    void geographicRestrictionIsReturnedAtOnce() throws Exception {
        scriptAll(refusal("UNPLAYABLE", "The uploader has not made this video available in your "
                + "country"));

        assertInstanceOf(GeographicRestrictionException.class, fetch().failure());
        assertEquals(1, youtube.playerRequests.size());
    }

    @Test
    void privateVideoIsReturnedAtOnce() throws Exception {
        scriptAll("{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\","
                + "\"reason\":\"Sign in to confirm\",\"messages\":[\"This is a private video.\"]}}");

        assertInstanceOf(PrivateContentException.class, fetch().failure());
        assertEquals(1, youtube.playerRequests.size());
    }

    @Test
    void refusalWithAStatusAboutTheVideoIsReturnedAtOnce() throws Exception {
        scriptAll(refusal("LIVE_STREAM_OFFLINE", "This live event will begin in a few moments."));

        final PlayerResult result = fetch();

        assertEquals(ContentNotAvailableException.class, result.failure().getClass());
        assertEquals(1, youtube.playerRequests.size());
    }

    @Test
    void genericRefusalOfAllClientsIsReturnedAfterTryingThem() throws Exception {
        scriptAll(refusal("ERROR", "This video is unavailable"));

        final PlayerResult result = fetch();

        assertEquals(ContentNotAvailableException.class, result.failure().getClass());
        // The first client is returned, and all of them were asked
        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
        assertEquals(List.of("VISIONOS", "IOS", "ANDROID_VR", "ANDROID"), youtube.playerRequests);
    }

    @Test
    void identicalBotChecksDoNotStopTheChain() throws Exception {
        scriptAll(botCheck());
        youtube.playerResponses.put("ANDROID", ok());

        final PlayerResult result = fetch();

        // The same refusal from several clients must not hide that a later one is served
        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.ANDROID, result.client());
        assertEquals(List.of("VISIONOS", "IOS", "ANDROID_VR", "ANDROID"), youtube.playerRequests);
    }

    @Test
    void identicalBotChecksFromAllClientsReturnTheFirstOne() throws Exception {
        scriptAll(botCheck());

        final PlayerResult result = fetch();

        assertInstanceOf(SignInConfirmNotBotException.class, result.failure());
        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
        assertEquals(4, youtube.playerRequests.size());
    }

    @Test
    void differentRefusalsTryAllClientsAndReturnTheFirstOne() throws Exception {
        youtube.playerResponses.put("VISIONOS", botCheck());
        youtube.playerResponses.put("IOS", refusal("UNPLAYABLE", "Not available 1"));
        youtube.playerResponses.put("ANDROID_VR", refusal("ERROR", "Not available 2"));
        youtube.playerResponses.put("ANDROID", refusal("UNPLAYABLE", "Not available 3"));

        final PlayerResult result = fetch();

        assertEquals(List.of("VISIONOS", "IOS", "ANDROID_VR", "ANDROID"), youtube.playerRequests);
        assertInstanceOf(SignInConfirmNotBotException.class, result.failure());
        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
        assertNotNull(result.playerResponse().getObject("playabilityStatus"));
    }

    // Remote config

    @AfterEach
    void resetRemoteConfig() {
        YoutubeRemoteConfig.reset();
        SignedRemoteConfig.uninstallTestKey();
        YoutubeStreamHelper.clearClientHealth();
    }

    @Test
    void remoteConfigChangesWhichClientsAreUsedAndInWhichOrder() throws Exception {
        scriptAll(ok());
        SignedRemoteConfig.apply("{\"schemaVersion\":1,\"revision\":1,\"player\":"
                + "{\"chain\":[\"ANDROID\",\"IOS\"]}}");

        final PlayerResult result = YoutubeStreamHelper.getPlayerResponse(
                ContentCountry.DEFAULT, Localization.DEFAULT, VIDEO_ID);

        assertEquals(YoutubePlayerClient.ANDROID, result.client());
        assertEquals(List.of("ANDROID"), youtube.playerRequests);
    }

    @Test
    void clientWhichTheRemoteConfigDoesNotListIsNeverAsked() throws Exception {
        scriptAll(botCheck());
        SignedRemoteConfig.apply("{\"schemaVersion\":1,\"revision\":1,\"player\":"
                + "{\"chain\":[\"IOS\",\"ANDROID\"]}}");

        final PlayerResult result = YoutubeStreamHelper.getPlayerResponse(
                ContentCountry.DEFAULT, Localization.DEFAULT, VIDEO_ID);

        assertInstanceOf(SignInConfirmNotBotException.class, result.failure());
        assertEquals(List.of("IOS", "ANDROID"), youtube.playerRequests);
    }

    @Test
    void remoteConfigVersionAndUserAgentAreSentToYouTube() throws Exception {
        scriptAll(ok());
        SignedRemoteConfig.apply("{\"schemaVersion\":1,\"revision\":1,\"player\":"
                + "{\"clients\":{\"VISIONOS\":{\"clientVersion\":\"1.09\","
                + "\"userAgent\":\"Custom/1.09\"}}}}");

        YoutubeStreamHelper.getPlayerResponse(ContentCountry.DEFAULT, Localization.DEFAULT,
                VIDEO_ID);

        assertEquals(List.of("1.09"), youtube.playerClientVersions);
        assertEquals(List.of("Custom/1.09"), youtube.playerUserAgents);
    }

    @Test
    void builtInVersionAndUserAgentAreSentWithoutRemoteConfig() throws Exception {
        scriptAll(ok());

        YoutubeStreamHelper.getPlayerResponse(ContentCountry.DEFAULT, Localization.DEFAULT,
                VIDEO_ID);

        assertEquals(List.of("1.04"), youtube.playerClientVersions);
        assertEquals(List.of(YoutubePlayerClient.VISIONOS.getUserAgent(Localization.DEFAULT)),
                youtube.playerUserAgents);
    }

    @Test
    void applyingRemoteConfigGivesFailedClientsAnotherChance() throws Exception {
        scriptAll(ok());
        youtube.playerResponses.put("VISIONOS", botCheck());
        // Three failures in a row, which is the threshold of the shared health
        for (int i = 0; i < 3; i++) {
            YoutubeStreamHelper.getPlayerResponse(ContentCountry.DEFAULT, Localization.DEFAULT,
                    VIDEO_ID);
        }
        youtube.playerRequests.clear();
        assertEquals(YoutubePlayerClient.IOS, YoutubeStreamHelper.getPlayerResponse(
                ContentCountry.DEFAULT, Localization.DEFAULT, VIDEO_ID).client());
        assertEquals(List.of("IOS"), youtube.playerRequests);

        SignedRemoteConfig.apply("{\"schemaVersion\":1,\"revision\":1}");
        youtube.playerRequests.clear();
        YoutubeStreamHelper.getPlayerResponse(ContentCountry.DEFAULT, Localization.DEFAULT,
                VIDEO_ID);

        // VISIONOS, which was tried last, is first again
        assertEquals("VISIONOS", youtube.playerRequests.get(0));
    }

    // Other languages: the refusals are worded in the language of the request

    private static final Localization GERMAN = new Localization("de", "DE");
    private static final String GERMAN_AGE_REASON = "Melde dich an, um dein Alter zu bestätigen";
    private static final String GERMAN_BOT_REASON = "Melde dich an, um zu bestätigen, dass du "
            + "kein Bot bist";

    @Test
    void refusalInAnotherLanguageIsJudgedByItsEnglishWording() throws Exception {
        youtube.playerResponses.put("VISIONOS|de-DE", refusal("LOGIN_REQUIRED", GERMAN_AGE_REASON));
        youtube.playerResponses.put("VISIONOS|en-GB",
                refusal("LOGIN_REQUIRED", "Sign in to confirm your age"));

        final PlayerResult result = fetch(GERMAN);

        assertInstanceOf(AgeRestrictedContentException.class, result.failure());
        assertEquals(List.of("VISIONOS", "VISIONOS"), youtube.playerRequests);
        assertEquals(List.of("de-DE", "en-GB"), youtube.playerRequestLanguages);
    }

    @Test
    void responseOfAnotherLanguageStaysTheOneOfTheUser() throws Exception {
        youtube.playerResponses.put("VISIONOS|de-DE", refusal("LOGIN_REQUIRED", GERMAN_AGE_REASON));
        youtube.playerResponses.put("VISIONOS|en-GB",
                refusal("LOGIN_REQUIRED", "Sign in to confirm your age"));

        final PlayerResult result = fetch(GERMAN);

        // Its error message is shown to the user, in their language
        assertEquals(GERMAN_AGE_REASON,
                result.playerResponse().getObject("playabilityStatus").getString("reason"));
    }

    @Test
    void botCheckInAnotherLanguageFallsBackToTheNextClient() throws Exception {
        youtube.playerResponses.put("VISIONOS|de-DE", refusal("LOGIN_REQUIRED", GERMAN_BOT_REASON));
        youtube.playerResponses.put("VISIONOS|en-GB", botCheck());
        youtube.playerResponses.put("IOS", ok());

        final PlayerResult result = fetch(GERMAN);

        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.IOS, result.client());
    }

    @Test
    void geographicRestrictionInAnotherLanguageIsRecognized() throws Exception {
        youtube.playerResponses.put("VISIONOS|de-DE",
                refusal("UNPLAYABLE", "Dieses Video ist in deinem Land nicht verfügbar"));
        youtube.playerResponses.put("VISIONOS|en-GB", refusal("UNPLAYABLE",
                "The uploader has not made this video available in your country"));

        final PlayerResult result = fetch(GERMAN);

        assertInstanceOf(GeographicRestrictionException.class, result.failure());
        assertEquals(List.of("VISIONOS", "VISIONOS"), youtube.playerRequests);
    }

    @Test
    void playableResponseOfAnotherLanguageIsNotRequestedAgain() throws Exception {
        scriptAll(ok());

        assertNull(fetch(GERMAN).failure());
        assertEquals(List.of("de-DE"), youtube.playerRequestLanguages);
    }

    @Test
    void englishIsNotRequestedAgainForAnEnglishLocalization() throws Exception {
        scriptAll(refusal("LOGIN_REQUIRED", "Sign in to confirm your age"));

        // Another country, same language
        fetch(new Localization("en", "US"));

        assertEquals(List.of("en-US"), youtube.playerRequestLanguages);
    }

    @Test
    void failureOfTheEnglishRequestKeepsTheJudgementOfTheFirstResponse() throws Exception {
        youtube.playerResponses.put("VISIONOS|de-DE", refusal("LOGIN_REQUIRED", GERMAN_BOT_REASON));
        youtube.playerFailures.put("VISIONOS|en-GB", new IOException("offline"));
        youtube.playerResponses.put("IOS", ok());

        final PlayerResult result = fetch(GERMAN);

        // A refusal which says nothing specific is still taken as the one of the client
        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.IOS, result.client());
    }

    @Test
    void englishAnswerWhichIsPlayableIsNotTrusted() throws Exception {
        youtube.playerResponses.put("VISIONOS|de-DE", refusal("LOGIN_REQUIRED", GERMAN_AGE_REASON));
        youtube.playerResponses.put("VISIONOS|en-GB", ok());
        youtube.playerResponses.put("IOS", ok());

        final PlayerResult result = fetch(GERMAN);

        // The response which is used has no streams, so it must not be taken for a success
        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.IOS, result.client());
    }

    @Test
    void cachedVisitorDataRejectedInAnotherLanguageIsReplaced() throws Exception {
        scriptAll(ok());
        fetch(GERMAN);
        assertEquals(List.of("VISIONOS"), youtube.visitorRequestClients);

        youtube.playerResponses.put("VISIONOS|de-DE", refusal("LOGIN_REQUIRED", GERMAN_BOT_REASON));
        youtube.playerResponses.put("VISIONOS|en-GB", botCheck());
        fetch(GERMAN);

        // The bot check was recognized in English, so a new visitorData was requested for the
        // client, before the next one was tried
        assertEquals(List.of("VISIONOS", "VISIONOS", "IOS"), youtube.visitorRequestClients);
    }

    // Errors which another client would not fix

    @Test
    void networkErrorIsNotRetriedWithAnotherClient() {
        scriptAll(ok());
        youtube.playerFailures.put("VISIONOS", new IOException("offline"));

        assertThrows(IOException.class, this::fetch);
        assertEquals(List.of("VISIONOS"), youtube.playerRequests);
    }

    @Test
    void rateLimitIsNotRetriedWithAnotherClient() {
        scriptAll(ok());
        youtube.playerCaptchas.put("VISIONOS",
                new ReCaptchaException("rate limited", "https://youtube.com"));

        assertThrows(ReCaptchaException.class, this::fetch);
        assertEquals(List.of("VISIONOS"), youtube.playerRequests);
    }

    @Test
    void transientNetworkErrorIsRepeatedWithTheSameClient() throws Exception {
        scriptAll(ok());
        youtube.transientFailuresLeft.put("VISIONOS", 1);

        final PlayerResult result = fetch();

        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
        assertEquals(List.of("VISIONOS", "VISIONOS"), youtube.playerRequests);
    }

    @Test
    void serverErrorIsRepeatedWithTheSameClient() throws Exception {
        scriptAll(ok());
        youtube.serverErrorsLeft.put("VISIONOS", 2);

        final PlayerResult result = fetch();

        assertNull(result.failure());
        assertEquals(YoutubePlayerClient.VISIONOS, result.client());
        assertEquals(3, youtube.playerRequests.size());
    }

    @Test
    void persistentServerErrorIsAnIoErrorAndNotAnotherClient() {
        scriptAll(ok());
        youtube.serverErrorsLeft.put("VISIONOS", 10);

        final IOException e = assertThrows(IOException.class, this::fetch);

        assertTrue(e.getMessage().contains("503"));
        assertEquals(List.of("VISIONOS", "VISIONOS", "VISIONOS"), youtube.playerRequests);
    }

    // Health

    @Test
    void clientWhichFailedBeforeAnotherWorkedIsTriedLastFromThenOn() throws Exception {
        scriptAll(ok());
        youtube.playerResponses.put("VISIONOS", botCheck());

        fetch();
        youtube.playerRequests.clear();
        final PlayerResult second = fetch();

        // The threshold of the health in this test is 1, so VISIONOS is now tried last
        assertEquals(YoutubePlayerClient.IOS, second.client());
        assertEquals(List.of("IOS"), youtube.playerRequests);
    }

    @Test
    void clientsAreNotBlamedWhenAllOfThemFail() throws Exception {
        youtube.playerResponses.put("VISIONOS", botCheck());
        youtube.playerResponses.put("IOS", refusal("UNPLAYABLE", "Not available 1"));
        youtube.playerResponses.put("ANDROID_VR", refusal("ERROR", "Not available 2"));
        youtube.playerResponses.put("ANDROID", refusal("UNPLAYABLE", "Not available 3"));
        fetch();

        // They would all be unhealthy with a threshold of 1 if the failures had been recorded
        assertEquals(CHAIN, health.order(CHAIN));
    }

    @Test
    void refusalFromTheVideoKeepsTheClientHealthy() throws Exception {
        health.recordFailure(YoutubePlayerClient.VISIONOS);
        youtube.playerResponses.put("IOS", refusal("LOGIN_REQUIRED",
                "Sign in to confirm your age"));

        assertInstanceOf(AgeRestrictedContentException.class, fetch().failure());
        assertEquals(List.of("IOS"), youtube.playerRequests);
        assertEquals(YoutubePlayerClient.IOS, health.order(CHAIN).get(0));
    }

    // Visitor data

    @Test
    void visitorDataIsRequestedOncePerClient() throws Exception {
        scriptAll(ok());

        fetch();
        fetch();

        assertEquals(1, youtube.visitorRequests);
    }

    @Test
    void visitorDataOfEachClientIsRequestedWhenItIsTried() throws Exception {
        scriptAll(ok());
        youtube.playerResponses.put("VISIONOS", botCheck());

        fetch();

        assertEquals(2, youtube.visitorRequests);
    }

    @Test
    void clientsAreDistinct() {
        assertEquals(CHAIN.size(), CHAIN.stream().map(YoutubePlayerClient::getClientName)
                .distinct().count());
        assertNotEquals(YoutubePlayerClient.ANDROID.getUserAgent(null),
                YoutubePlayerClient.ANDROID_VR.getUserAgent(null));
        assertTrue(CHAIN.stream().allMatch(c -> c.createRequestInfo().clientInfo.clientName
                .equals(c.getClientName())));
    }
}
