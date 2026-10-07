package org.schabi.newpipe.extractor.services.youtube;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonParserException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * What the page of the embedded player of a video says about itself, which the embedded client
 * has to send back to be served: the context of the client as the page knows it, with its
 * encrypted tokens, and the flags which tell that the page is allowed to embed.
 *
 * <p>
 * The page is {@code https://www.youtube.com/embed/<video id>?html5=1}, and the configuration is
 * the JSON object which it gives to {@code ytcfg.set(...)}.
 * </p>
 *
 * @param context            the context of the client, to send in the requests
 * @param clientId           the number of the client
 * @param visitorData        the visitor data of the page
 * @param encryptedHostFlags the flags of the host which embeds, or {@code null}
 */
record YoutubeEmbedConfig(@Nonnull JsonObject context,
                          @Nonnull String clientId,
                          @Nullable String visitorData,
                          @Nullable String encryptedHostFlags) {

    private static final String SET_CONFIG = "ytcfg.set(";
    private static final String EMBEDDED_PLAYER_CONTEXT_CONFIG =
            "WEB_PLAYER_CONTEXT_CONFIG_ID_EMBEDDED_PLAYER";

    /**
     * @param html the page
     * @return what it says
     * @throws ParsingException if the page has no configuration or it is not what is expected
     */
    @Nonnull
    static YoutubeEmbedConfig parse(@Nonnull final String html) throws ParsingException {
        final JsonObject config = extractConfig(html);

        final JsonObject context = config.getObject("INNERTUBE_CONTEXT");
        if (context.getObject("client").getString("clientName") == null) {
            throw new ParsingException("The embedded page has no client context");
        }
        final String clientId = String.valueOf(config.get("INNERTUBE_CONTEXT_CLIENT_NAME"));
        if ("null".equals(clientId)) {
            throw new ParsingException("The embedded page has no client number");
        }

        return new YoutubeEmbedConfig(context, clientId, config.getString("VISITOR_DATA"),
                config.getObject("WEB_PLAYER_CONTEXT_CONFIGS")
                        .getObject(EMBEDDED_PLAYER_CONTEXT_CONFIG)
                        .getString("encryptedHostFlags"));
    }

    /**
     * Reads the object which the page passes to {@code ytcfg.set(}, by finding where it ends, as
     * it is followed by other code.
     */
    @Nonnull
    static JsonObject extractConfig(@Nonnull final String html) throws ParsingException {
        final int call = html.indexOf(SET_CONFIG);
        if (call < 0) {
            throw new ParsingException("The embedded page has no configuration");
        }
        final int start = call + SET_CONFIG.length();
        if (start >= html.length() || html.charAt(start) != '{') {
            throw new ParsingException("The configuration of the embedded page is not an object");
        }

        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < html.length(); i++) {
            final char c = html.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    try {
                        return JsonParser.object().from(html.substring(start, i + 1));
                    } catch (final JsonParserException e) {
                        throw new ParsingException(
                                "The configuration of the embedded page is not valid", e);
                    }
                }
            }
        }
        throw new ParsingException("The configuration of the embedded page does not end");
    }
}
