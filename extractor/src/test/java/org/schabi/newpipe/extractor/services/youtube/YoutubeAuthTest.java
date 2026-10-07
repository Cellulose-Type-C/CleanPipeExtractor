package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

class YoutubeAuthTest {

    private static final String WWW = YoutubeAuth.YOUTUBE_ORIGIN;
    private static final String MUSIC = YoutubeAuth.YOUTUBE_MUSIC_ORIGIN;

    /** A provider which the tests change as they like. */
    private static final class TestProvider implements YoutubeAuthProvider {
        Map<String, String> cookies = new LinkedHashMap<>();
        int authUser;
        String onBehalfOfUser;
        final AtomicInteger rejections = new AtomicInteger();
        RuntimeException failure;

        @Override
        public Map<String, String> getCookies() {
            if (failure != null) {
                throw failure;
            }
            return cookies;
        }

        @Override
        public int getAuthUser() {
            return authUser;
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

    private final TestProvider provider = new TestProvider();
    private final AtomicLong nanos = new AtomicLong(1_000_000_000_000L);

    @BeforeEach
    void setUp() {
        YoutubeAuth.setProvider(provider);
        YoutubeAuth.setClocks(nanos::get, () -> 1_700_000_000L);
        provider.cookies.put("SAPISID", "abcDEF123/xyz_-");
        provider.cookies.put("__Secure-1PAPISID", "one-p-value");
        provider.cookies.put("__Secure-3PAPISID", "three-p-value");
        provider.cookies.put("SID", "sid-value");
    }

    @AfterEach
    void tearDown() {
        YoutubeAuth.setProvider(null);
        YoutubeAuth.resetClocks();
    }

    private static Map<String, List<String>> pageHeaders() {
        return Map.of("Cookie", List.of("SOCS=CAE="), "Referer", List.of(WWW));
    }

    // The Authorization header

    @Test
    void authorizationHasOneHashForEachOfTheCookies() {
        // The hashes were computed with Python's hashlib, independently of the code
        assertEquals("SAPISIDHASH 1700000000_713afe75eb07ed045ea21585921bf52f35125ffd"
                        + " SAPISID1PHASH 1700000000_a3276488744eb64427a818124a782f7ed1b32a98"
                        + " SAPISID3PHASH 1700000000_ae9f613fa399176e8cc53372d1b00dbb01b9841c",
                YoutubeAuth.createAuthorization(provider.cookies, WWW, 1_700_000_000L));
    }

    @Test
    void authorizationDependsOnTheOrigin() {
        assertTrue(YoutubeAuth.createAuthorization(provider.cookies, MUSIC, 1_700_000_000L)
                .startsWith("SAPISIDHASH 1700000000_9157d019afea47549ac8d2467dd24c53b944fa42 "));
    }

    @Test
    void authorizationOnlyHasTheHashesOfTheCookiesWhichExist() {
        assertEquals("SAPISIDHASH 1700000000_713afe75eb07ed045ea21585921bf52f35125ffd",
                YoutubeAuth.createAuthorization(Map.of("SAPISID", "abcDEF123/xyz_-"), WWW,
                        1_700_000_000L));
        assertNull(YoutubeAuth.createAuthorization(Map.of("SID", "x"), WWW, 1_700_000_000L));
        assertNull(YoutubeAuth.createAuthorization(Map.of("SAPISID", ""), WWW, 1_700_000_000L));
    }

    // The headers

    @Test
    void nobodySignedInChangesNothing() {
        YoutubeAuth.setProvider(null);
        final Map<String, List<String>> headers = pageHeaders();

        assertSame(headers, YoutubeAuth.addAccount(headers, WWW));
    }

    @Test
    void accountIsAddedToTheHeaders() {
        final Map<String, List<String>> result = YoutubeAuth.addAccount(pageHeaders(), WWW);

        assertEquals(List.of("SOCS=CAE=; SAPISID=abcDEF123/xyz_-; __Secure-1PAPISID=one-p-value; "
                + "__Secure-3PAPISID=three-p-value; SID=sid-value"), result.get("Cookie"));
        assertEquals(1, result.get("Authorization").size());
        assertTrue(result.get("Authorization").get(0).startsWith("SAPISIDHASH 1700000000_"));
        assertEquals(List.of("0"), result.get("X-Goog-AuthUser"));
        assertEquals(List.of(WWW), result.get("X-Origin"));
        assertEquals(List.of(WWW), result.get("Origin"));
        assertFalse(result.containsKey("X-Goog-PageId"));
        // What was there stays
        assertEquals(List.of(WWW), result.get("Referer"));
    }

    @Test
    void headersWhichWerePassedAreNotChanged() {
        final Map<String, List<String>> headers = new LinkedHashMap<>(pageHeaders());

        YoutubeAuth.addAccount(headers, WWW);

        assertEquals(pageHeaders(), headers);
    }

    @Test
    void musicGetsItsOwnOrigin() {
        final Map<String, List<String>> result = YoutubeAuth.addAccount(pageHeaders(), MUSIC);

        assertEquals(List.of(MUSIC), result.get("Origin"));
        assertEquals(List.of(MUSIC), result.get("X-Origin"));
        assertTrue(result.get("Authorization").get(0)
                .startsWith("SAPISIDHASH 1700000000_9157d019afea47549ac8d2467dd24c53b944fa42"));
    }

    @Test
    void cookiesOfTheAccountWinOverTheOnesOfTheRequest() {
        provider.cookies.put("SOCS", "CAISAiAD");

        final Map<String, List<String>> result = YoutubeAuth.addAccount(pageHeaders(), WWW);

        assertTrue(result.get("Cookie").get(0).startsWith("SOCS=CAISAiAD; SAPISID="));
        assertEquals(1, result.get("Cookie").get(0).split("SOCS=", -1).length - 1);
    }

    @Test
    void accountIndexAndBrandAccountAreSent() {
        provider.authUser = 2;
        provider.onBehalfOfUser = "1234567890";

        final Map<String, List<String>> result = YoutubeAuth.addAccount(pageHeaders(), WWW);

        assertEquals(List.of("2"), result.get("X-Goog-AuthUser"));
        assertEquals(List.of("1234567890"), result.get("X-Goog-PageId"));
    }

    @Test
    void negativeAccountIndexIsZero() {
        provider.authUser = -3;

        assertEquals(List.of("0"),
                YoutubeAuth.addAccount(pageHeaders(), WWW).get("X-Goog-AuthUser"));
    }

    // What is sent, and what is not

    @Test
    void cookiesWhichCouldInjectAnotherHeaderAreNotSent() {
        provider.cookies.put("EVIL", "a\r\nX-Injected: yes");
        provider.cookies.put("EVIL2", "a; b=c");
        provider.cookies.put("EVIL3", "with space");
        provider.cookies.put("EV IL", "x");
        provider.cookies.put("bad\nname", "x");
        provider.cookies.put("QUOTE", "\"x\"");

        final String cookieHeader = YoutubeAuth.addAccount(pageHeaders(), WWW).get("Cookie")
                .get(0);

        assertFalse(cookieHeader.contains("EVIL"), cookieHeader);
        assertFalse(cookieHeader.contains("EV IL"), cookieHeader);
        assertFalse(cookieHeader.contains("bad"), cookieHeader);
        assertFalse(cookieHeader.contains("QUOTE"), cookieHeader);
        assertFalse(cookieHeader.contains("\n"));
        assertTrue(cookieHeader.contains("SAPISID=abcDEF123/xyz_-"));
    }

    @Test
    void valuesWhichAreUsualInGoogleCookiesAreSent() {
        provider.cookies.put("LOGIN_INFO", "AFmmF2sw:QUQ3MjNmeV_a-b%3D%3D");
        provider.cookies.put("__Secure-1PSID", "g.a000abcDEF.ghi_jkl-mno/pq");
        provider.cookies.put("EMPTY", "");

        final String cookieHeader = YoutubeAuth.addAccount(pageHeaders(), WWW).get("Cookie")
                .get(0);

        assertTrue(cookieHeader.contains("LOGIN_INFO=AFmmF2sw:QUQ3MjNmeV_a-b%3D%3D"));
        assertTrue(cookieHeader.contains("__Secure-1PSID=g.a000abcDEF.ghi_jkl-mno/pq"));
        assertTrue(cookieHeader.contains("EMPTY="));
    }

    @Test
    void brandAccountWhichCouldInjectAnotherHeaderIsNotSent() {
        provider.onBehalfOfUser = "123\r\nX-Injected: yes";

        assertFalse(YoutubeAuth.addAccount(pageHeaders(), WWW).containsKey("X-Goog-PageId"));
        assertNull(YoutubeAuth.getOnBehalfOfUser());
    }

    @Test
    void sessionWithoutTheCookiesOfAnAccountIsNotASession() {
        provider.cookies.clear();
        provider.cookies.put("SID", "x");
        provider.cookies.put("PREF", "y");

        assertFalse(YoutubeAuth.isSignedIn());
        final Map<String, List<String>> headers = pageHeaders();
        assertSame(headers, YoutubeAuth.addAccount(headers, WWW));
    }

    @Test
    void invalidSapisidIsNotASession() {
        provider.cookies.clear();
        provider.cookies.put("SAPISID", "a b");

        assertFalse(YoutubeAuth.isSignedIn());
    }

    @Test
    void providerWithoutCookiesIsSignedOut() {
        provider.cookies = null;
        assertFalse(YoutubeAuth.isSignedIn());

        provider.cookies = Map.of();
        assertFalse(YoutubeAuth.isSignedIn());
    }

    @Test
    void providerWhichFailsIsSignedOut() {
        provider.failure = new IllegalStateException("keystore");

        assertFalse(YoutubeAuth.isSignedIn());
        final Map<String, List<String>> headers = pageHeaders();
        assertSame(headers, YoutubeAuth.addAccount(headers, WWW));
    }

    @Test
    void signedInStateFollowsTheProvider() {
        assertTrue(YoutubeAuth.isSignedIn());

        provider.cookies = Map.of();

        assertFalse(YoutubeAuth.isSignedIn());
    }

    // Brand account in the request

    private static String contextOf(final String clientName) throws Exception {
        final InnertubeClientRequestInfo info = clientName.equals("WEB")
                ? InnertubeClientRequestInfo.ofWebClient()
                : YoutubePlayerClient.IOS.createRequestInfo();
        final JsonObject body = JsonParser.object().from(com.grack.nanojson.JsonWriter.string(
                YoutubeParsingHelper.prepareJsonBuilder(Localization.DEFAULT,
                        ContentCountry.DEFAULT, info, null).done()));
        return body.getObject("context").getObject("user").getString("onBehalfOfUser");
    }

    @Test
    void brandAccountIsNeverInTheContextOfAnotherRequest() throws Exception {
        provider.onBehalfOfUser = "1234567890";

        assertNull(contextOf("WEB"));
        assertNull(contextOf("IOS"));
        assertNull(YoutubeParsingHelper.prepareDesktopJsonBuilder(Localization.DEFAULT,
                ContentCountry.DEFAULT).done().getObject("context").getObject("user")
                .getString("onBehalfOfUser"));
    }

    @Test
    void brandAccountIsInTheDesktopContextOfARequestMadeAsTheAccount() throws Exception {
        provider.onBehalfOfUser = "1234567890";

        assertEquals("1234567890", YoutubeParsingHelper.prepareDesktopJsonBuilder(
                        Localization.DEFAULT, ContentCountry.DEFAULT, true).done()
                .getObject("context").getObject("user").getString("onBehalfOfUser"));
    }

    @Test
    void googleAccountHasNoOnBehalfOfUser() throws Exception {
        assertNull(YoutubeParsingHelper.prepareDesktopJsonBuilder(Localization.DEFAULT,
                ContentCountry.DEFAULT, true).done().getObject("context").getObject("user")
                .getString("onBehalfOfUser"));
    }

    @Test
    void nobodySignedInHasNoOnBehalfOfUser() throws Exception {
        provider.onBehalfOfUser = "1234567890";
        provider.cookies = Map.of();

        assertNull(YoutubeParsingHelper.prepareDesktopJsonBuilder(Localization.DEFAULT,
                ContentCountry.DEFAULT, true).done().getObject("context").getObject("user")
                .getString("onBehalfOfUser"));
    }

    @Test
    void onlySomeEndpointsAreRequestedAsTheAccount() {
        assertTrue(YoutubeAuth.sendsAccountTo("search"));
        assertTrue(YoutubeAuth.sendsAccountTo("account/account_menu"));
        for (final String other : List.of("next", "browse", "player", "guide", "visitor_id",
                "get_transcript", "reel/reel_item_watch", "music/get_search_suggestions", "")) {
            assertFalse(YoutubeAuth.sendsAccountTo(other), other);
        }
    }

    // A session which YouTube does not accept

    private static JsonObject response(final String loggedOut) throws Exception {
        return JsonParser.object().from("{\"responseContext\":{\"mainAppWebResponseContext\":"
                + "{" + loggedOut + "}}}");
    }

    @Test
    void loggedOutAnswerToASignedInRequestIsReported() throws Exception {
        YoutubeAuth.checkSessionIsAccepted(response("\"loggedOut\":true"));

        assertEquals(1, provider.rejections.get());
    }

    @Test
    void loggedInAnswerIsNotReported() throws Exception {
        YoutubeAuth.checkSessionIsAccepted(response("\"loggedOut\":false"));
        YoutubeAuth.checkSessionIsAccepted(response(""));
        YoutubeAuth.checkSessionIsAccepted(new JsonObject());

        assertEquals(0, provider.rejections.get());
    }

    @Test
    void loggedOutAnswerWithoutAnAccountIsNotReported() throws Exception {
        provider.cookies = Map.of();

        YoutubeAuth.checkSessionIsAccepted(response("\"loggedOut\":true"));

        assertEquals(0, provider.rejections.get());
    }

    @Test
    void rejectionIsReportedOnceAtATime() throws Exception {
        for (int i = 0; i < 10; i++) {
            YoutubeAuth.checkSessionIsAccepted(response("\"loggedOut\":true"));
        }
        assertEquals(1, provider.rejections.get());

        nanos.addAndGet(29_000_000_000L);
        YoutubeAuth.checkSessionIsAccepted(response("\"loggedOut\":true"));
        assertEquals(1, provider.rejections.get());

        nanos.addAndGet(2_000_000_000L);
        YoutubeAuth.checkSessionIsAccepted(response("\"loggedOut\":true"));
        assertEquals(2, provider.rejections.get());
    }

    @Test
    void failureOfTheCallbackIsNotPassedOn() throws Exception {
        YoutubeAuth.setProvider(new YoutubeAuthProvider() {
            @Override
            public Map<String, String> getCookies() {
                return provider.cookies;
            }

            @Override
            public void onSessionRejected() {
                throw new IllegalStateException("callback failed");
            }
        });

        YoutubeAuth.checkSessionIsAccepted(response("\"loggedOut\":true"));
    }
}
