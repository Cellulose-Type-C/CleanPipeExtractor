package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.grack.nanojson.JsonObject;

import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.exceptions.ParsingException;

class YoutubeEmbedConfigTest {

    private static String page(final String config) {
        return "<html><head><script nonce=\"x\">window.a = 1;ytcfg.set(" + config
                + ");window.b = {\"c\": 2};</script></head></html>";
    }

    private static final String MINIMAL = "{\"INNERTUBE_CONTEXT\":{\"client\":{"
            + "\"clientName\":\"WEB_EMBEDDED_PLAYER\",\"clientVersion\":\"2.2\"}},"
            + "\"INNERTUBE_CONTEXT_CLIENT_NAME\":56}";

    @Test
    void contextAndClientAreRead() throws Exception {
        final YoutubeEmbedConfig config = YoutubeEmbedConfig.parse(page(MINIMAL));

        assertEquals("WEB_EMBEDDED_PLAYER",
                config.context().getObject("client").getString("clientName"));
        assertEquals("56", config.clientId());
        assertNull(config.visitorData());
        assertNull(config.encryptedHostFlags());
    }

    @Test
    void visitorDataAndHostFlagsAreRead() throws Exception {
        final YoutubeEmbedConfig config = YoutubeEmbedConfig.parse(page("{"
                + "\"INNERTUBE_CONTEXT\":{\"client\":{\"clientName\":\"WEB_EMBEDDED_PLAYER\"}},"
                + "\"INNERTUBE_CONTEXT_CLIENT_NAME\":56,\"VISITOR_DATA\":\"visitor\","
                + "\"WEB_PLAYER_CONTEXT_CONFIGS\":{\"WEB_PLAYER_CONTEXT_CONFIG_ID_EMBEDDED_PLAYER\":"
                + "{\"encryptedHostFlags\":\"flags\"}}}"));

        assertEquals("visitor", config.visitorData());
        assertEquals("flags", config.encryptedHostFlags());
    }

    @Test
    void bracesAndQuotesInStringsDoNotEndTheObject() throws Exception {
        final String tricky = MINIMAL.replace("\"INNERTUBE_CONTEXT_CLIENT_NAME\"",
                "\"TEXT\":\"a } b { \\\" } c\",\"INNERTUBE_CONTEXT_CLIENT_NAME\"");

        final JsonObject config = YoutubeEmbedConfig.extractConfig(page(tricky));

        assertEquals("a } b { \" } c", config.getString("TEXT"));
        assertEquals(56, config.getInt("INNERTUBE_CONTEXT_CLIENT_NAME"));
    }

    @Test
    void codeAfterTheObjectIsNotPartOfIt() throws Exception {
        final YoutubeEmbedConfig config = YoutubeEmbedConfig.parse(page(MINIMAL)
                + "<script>ytcfg.set({\"other\":1});</script>");

        assertEquals("56", config.clientId());
    }

    @Test
    void pageWithoutAConfigurationIsAFailure() {
        assertThrows(ParsingException.class,
                () -> YoutubeEmbedConfig.parse("<html>nothing here</html>"));
        assertThrows(ParsingException.class, () -> YoutubeEmbedConfig.parse(""));
    }

    @Test
    void configurationWhichIsNotAnObjectIsAFailure() {
        assertThrows(ParsingException.class, () -> YoutubeEmbedConfig.parse(
                "<script>ytcfg.set(\"text\");</script>"));
        assertThrows(ParsingException.class, () -> YoutubeEmbedConfig.parse("ytcfg.set("));
    }

    @Test
    void configurationWhichDoesNotEndIsAFailure() {
        assertThrows(ParsingException.class, () -> YoutubeEmbedConfig.parse(
                "<script>ytcfg.set({\"a\":{\"b\":1}"));
    }

    @Test
    void configurationWhichIsNotValidJsonIsAFailure() {
        assertThrows(ParsingException.class, () -> YoutubeEmbedConfig.parse(
                "<script>ytcfg.set({a: 1});</script>"));
    }

    @Test
    void configurationWithoutAClientIsAFailure() {
        assertThrows(ParsingException.class, () -> YoutubeEmbedConfig.parse(page("{}")));
        assertThrows(ParsingException.class, () -> YoutubeEmbedConfig.parse(page(
                "{\"INNERTUBE_CONTEXT\":{\"client\":{}},\"INNERTUBE_CONTEXT_CLIENT_NAME\":56}")));
        // Nor which client it is
        assertThrows(ParsingException.class, () -> YoutubeEmbedConfig.parse(page(
                "{\"INNERTUBE_CONTEXT\":{\"client\":{\"clientName\":\"X\"}}}")));
    }
}
