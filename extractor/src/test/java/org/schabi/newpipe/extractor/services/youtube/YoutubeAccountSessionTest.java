package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.exceptions.ParsingException;

import java.util.List;
import java.util.Map;

/**
 * Reading what the page of a video says to the account. The shape is the one of the pages of
 * October 2026, whose configuration is set in several parts.
 */
class YoutubeAccountSessionTest {

    private static YoutubeAccountSession parse(final String config) throws ParsingException {
        return YoutubeAccountSession.parse("<script>ytcfg.set({\"A\":1});ytcfg.set(" + config
                + ");var ytInitialPlayerResponse = {\"playabilityStatus\":{\"status\":\"OK\"}};"
                + "</script>", Map.of());
    }

    @Test
    void googleAccountItselfHasTheSessionOfTheUserAndNoBrandAccount() throws Exception {
        final YoutubeAccountSession session = parse("{\"VISITOR_DATA\":\"v\","
                + "\"DATASYNC_ID\":\"user||\",\"SESSION_INDEX\":\"0\",\"LOGGED_IN\":true}");

        assertEquals("v", session.visitorData());
        assertEquals("user", session.userSessionId());
        assertNull(session.delegatedSessionId());
        assertEquals(0, session.sessionIndex());
        assertTrue(session.loggedIn());
        assertTrue(session.isPlayable());
    }

    @Test
    void brandAccountIsTheFirstPartOfTheDataSyncId() throws Exception {
        final YoutubeAccountSession session = parse("{\"VISITOR_DATA\":\"v\","
                + "\"DATASYNC_ID\":\"brand||user\",\"SESSION_INDEX\":2}");

        assertEquals("brand", session.delegatedSessionId());
        assertEquals("user", session.userSessionId());
        assertEquals(2, session.sessionIndex());
        assertFalse(session.loggedIn());
    }

    @Test
    void sessionsWhichThePageSaysThemselvesWin() throws Exception {
        final YoutubeAccountSession session = parse("{\"VISITOR_DATA\":\"v\","
                + "\"DATASYNC_ID\":\"brand||user\",\"DELEGATED_SESSION_ID\":\"other-brand\","
                + "\"USER_SESSION_ID\":\"other-user\"}");

        assertEquals("other-brand", session.delegatedSessionId());
        assertEquals("other-user", session.userSessionId());
    }

    @Test
    void pageWithoutSessionsHasNone() throws Exception {
        final YoutubeAccountSession session = parse("{\"VISITOR_DATA\":\"v\"}");

        assertNull(session.userSessionId());
        assertNull(session.delegatedSessionId());
        assertNull(session.sessionIndex());
    }

    @Test
    void pageWithoutVisitorDataCanNotBeUsed() {
        assertThrows(ParsingException.class, () -> parse("{\"DATASYNC_ID\":\"user||\"}"));
        assertThrows(ParsingException.class,
                () -> YoutubeAccountSession.parse("<html>nothing</html>", Map.of()));
    }

    @Test
    void playabilityIsTheOneOfThePlayerResponseOfThePage() throws Exception {
        final YoutubeAccountSession session = YoutubeAccountSession.parse(
                "ytcfg.set({\"VISITOR_DATA\":\"v\"});var ytInitialPlayerResponse = "
                        + "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\",\"reason\":"
                        + "\"Sign in to confirm your age\"}};", Map.of());

        assertFalse(session.isPlayable());
        assertEquals("Sign in to confirm your age", session.playerResponse()
                .getObject("playabilityStatus").getString("reason"));
    }

    @Test
    void pageWithoutAPlayerResponseIsNotPlayable() throws Exception {
        final YoutubeAccountSession session = YoutubeAccountSession.parse(
                "ytcfg.set({\"VISITOR_DATA\":\"v\"});", Map.of());

        assertFalse(session.isPlayable());
        assertTrue(session.playerResponse().isEmpty());
    }

    @Test
    void cookiesOfTheVisitorAreReadFromTheResponseAndTheOthersAreNot() throws Exception {
        final YoutubeAccountSession session = YoutubeAccountSession.parse(
                "ytcfg.set({\"VISITOR_DATA\":\"v\"});", Map.of("set-cookie", List.of(
                        "VISITOR_INFO1_LIVE=abc; Domain=.youtube.com; Path=/; Secure",
                        "VISITOR_PRIVACY_METADATA=CgJJThIEGgAgQw%3D%3D; Path=/",
                        "SID=; Expires=Thu, 11-Jan-2024 13:56:39 GMT",
                        "PREF=f6=40000000; Path=/",
                        "YSC=")));

        assertEquals(Map.of("VISITOR_INFO1_LIVE", "abc",
                "VISITOR_PRIVACY_METADATA", "CgJJThIEGgAgQw%3D%3D"), session.browserCookies());
    }

    @Test
    void objectsAreReadUntilTheyEndWhateverTheirStringsHave() {
        final var objects = YoutubeAccountSession.extractObjects(
                "a({\"x\":\"} and { and \\\" in a string\",\"y\":{\"z\":1}}); a({\"w\":2});"
                        + " a(not an object); a({\"broken\":", "a(");

        assertEquals(2, objects.size());
        assertEquals("} and { and \" in a string", objects.get(0).getString("x"));
        assertEquals(1, objects.get(0).getObject("y").getInt("z"));
        assertEquals(2, objects.get(1).getInt("w"));
    }
}
