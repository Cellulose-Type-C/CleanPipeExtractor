package org.cleanpipe.extractor.services.youtube;

import static org.cleanpipe.extractor.NewPipe.getDownloader;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.generateConsentCookie;
import static org.cleanpipe.extractor.utils.Utils.isNullOrEmpty;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonParserException;
import org.cleanpipe.extractor.downloader.Response;
import org.cleanpipe.extractor.exceptions.ExtractionException;
import org.cleanpipe.extractor.exceptions.ParsingException;
import org.cleanpipe.extractor.localization.Localization;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the page of a video tells the browser of a signed in user, which the requests of the
 * {@code player} which take the account must agree with.
 *
 * <p>
 * YouTube ties the requests of an account to the session of its browser: the visitor data, the
 * session of the user (from the {@code DATASYNC_ID}, which goes in the {@code Authorization}
 * header), the index of the account among those which are signed in, and the cookies which say
 * who the visitor is. A request whose parts do not belong together is refused with "The page needs
 * to be reloaded". So they are all taken from the page of the video, requested with the cookies of
 * the account, which is what yt-dlp does too.
 * </p>
 *
 * <p>
 * The page also gives the player response of the website for the account. An age restriction
 * there does not rule out playback through YouTube Studio, which is still tried for a signed in
 * account. Other refusals from the page are returned without asking another client.
 * </p>
 *
 * @param visitorData        the visitor data of the browser
 * @param delegatedSessionId the brand account which is used, or {@code null} for the Google
 *                           account itself
 * @param userSessionId      the session of the user, or {@code null} if the page does not say
 * @param sessionIndex       the index of the account among the signed in ones, or {@code null}
 *                           if the page does not say
 * @param loggedIn           whether YouTube took the cookies for a signed in user
 * @param playerResponse     the player response of the website for the account, which is empty
 *                           if the page has none
 * @param browserCookies     the cookies which the page set which say who the visitor is, as
 *                           {@code name=value} pairs
 */
record YoutubeAccountSession(@Nonnull String visitorData,
                             @Nullable String delegatedSessionId,
                             @Nullable String userSessionId,
                             @Nullable Integer sessionIndex,
                             boolean loggedIn,
                             @Nonnull JsonObject playerResponse,
                             @Nonnull Map<String, String> browserCookies) {

    private static final String SET_CONFIG = "ytcfg.set(";
    private static final String INITIAL_PLAYER_RESPONSE = "ytInitialPlayerResponse = ";
    /** The cookies of a response which go with the visitor data. */
    private static final Set<String> BROWSER_COOKIES =
            Set.of("VISITOR_INFO1_LIVE", "VISITOR_PRIVACY_METADATA", "YSC", "__Secure-YNID");

    /**
     * Requests the page of a video with the cookies of the account and reads it.
     *
     * @param videoId      the video
     * @param localization the language of the page
     * @return what the page says
     * @throws ParsingException if the page does not have what is needed
     */
    @Nonnull
    static YoutubeAccountSession fetch(@Nonnull final String videoId,
                                       @Nonnull final String userAgent,
                                       @Nonnull final Localization localization)
            throws IOException, ExtractionException {
        final Response page = fetchPage("https://www.youtube.com/watch?v=" + videoId
                + "&bpctr=9999999999&has_verified=1", userAgent, localization);
        return parse(page.responseBody(), page.responseHeaders());
    }

    /**
     * Requests the page of a client with the cookies of the account, and reads its configuration,
     * which has the context which the client sends in its requests.
     *
     * @param url          the page of the client, such as the one of YouTube Studio
     * @param userAgent    the browser which requests it
     * @param localization the language of the page
     * @return the configuration of the page, which is empty if it has none
     */
    @Nonnull
    static JsonObject fetchClientConfig(@Nonnull final String url,
                                        @Nonnull final String userAgent,
                                        @Nonnull final Localization localization)
            throws IOException, ExtractionException {
        return readConfig(fetchPage(url, userAgent, localization).responseBody());
    }

    @Nonnull
    private static Response fetchPage(@Nonnull final String url,
                                      @Nonnull final String userAgent,
                                      @Nonnull final Localization localization)
            throws IOException, ExtractionException {
        final Map<String, List<String>> headers = new HashMap<>();
        headers.put("Cookie", List.of(generateConsentCookie()));
        headers.put("User-Agent", List.of(userAgent));
        final Map<String, List<String>> pageHeaders = YoutubeAuth.addAccountCookies(headers);
        final Response response = YoutubeRetry.withRetry(() -> YoutubeRetry.checkServerError(
                getDownloader().get(url, pageHeaders, localization)));
        // A 401/403/404 is not a usable watch/config page: parsing it would misreport the failure
        // (e.g. "no visitor data") or accept a login/consent page as a valid session.
        response.ensureSuccessResponseCode();
        return response;
    }

    /** @return the configuration of a page, which it sets in parts */
    @Nonnull
    static JsonObject readConfig(@Nonnull final String html) {
        final JsonObject config = new JsonObject();
        for (final JsonObject part : extractObjects(html, SET_CONFIG)) {
            config.putAll(part);
        }
        return config;
    }

    /**
     * Reads the page of a video.
     *
     * @param html    the page
     * @param headers the headers of the response, whose {@code Set-Cookie} are read
     * @return what the page says
     * @throws ParsingException if the page has no visitor data
     */
    @Nonnull
    static YoutubeAccountSession parse(@Nonnull final String html,
                                       @Nonnull final Map<String, List<String>> headers)
            throws ParsingException {
        final JsonObject config = readConfig(html);

        final String visitorData = config.getString("VISITOR_DATA");
        if (isNullOrEmpty(visitorData)) {
            throw new ParsingException("The page of the video has no visitor data");
        }

        // "DELEGATED_SESSION_ID||USER_SESSION_ID" for a brand account, "USER_SESSION_ID||" for
        // the Google account itself
        String delegated = emptyToNull(config.getString("DELEGATED_SESSION_ID"));
        String user = emptyToNull(config.getString("USER_SESSION_ID"));
        final String dataSyncId = config.getString("DATASYNC_ID");
        if (!isNullOrEmpty(dataSyncId)) {
            final int separator = dataSyncId.indexOf("||");
            final String first = separator < 0 ? dataSyncId : dataSyncId.substring(0, separator);
            final String second = separator < 0 ? "" : dataSyncId.substring(separator + 2);
            if (second.isEmpty()) {
                user = user != null ? user : emptyToNull(first);
            } else {
                delegated = delegated != null ? delegated : emptyToNull(first);
                user = user != null ? user : second;
            }
        }

        final JsonObject playerResponse = extractPlayerResponse(html);
        return new YoutubeAccountSession(visitorData, delegated, user,
                readSessionIndex(config.get("SESSION_INDEX")),
                config.getBoolean("LOGGED_IN", false),
                playerResponse,
                readBrowserCookies(headers));
    }

    /** @return whether the page lets the account watch the video */
    boolean isPlayable() {
        return "OK".equals(playerResponse.getObject("playabilityStatus").getString("status"));
    }

    @Nullable
    private static String emptyToNull(@Nullable final String text) {
        return isNullOrEmpty(text) ? null : text;
    }

    @Nullable
    private static Integer readSessionIndex(@Nullable final Object value) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value instanceof String) {
            try {
                return Integer.parseInt((String) value);
            } catch (final NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    @Nonnull
    private static Map<String, String> readBrowserCookies(
            @Nonnull final Map<String, List<String>> headers) {
        final Map<String, String> cookies = new HashMap<>();
        headers.forEach((name, values) -> {
            if (!"Set-Cookie".equalsIgnoreCase(name)) {
                return;
            }
            for (final String setCookie : values) {
                final String pair = setCookie.split(";", 2)[0].trim();
                final int separator = pair.indexOf('=');
                if (separator <= 0 || !BROWSER_COOKIES.contains(pair.substring(0, separator))) {
                    continue;
                }
                final String cookieName = pair.substring(0, separator);
                final String value = pair.substring(separator + 1);
                // An empty later Set-Cookie clears the cookie; it must not leave an older stale
                // value paired with the fresh visitor data. Last-cookie-wins, including deletion.
                if (value.isEmpty()) {
                    cookies.remove(cookieName);
                } else {
                    cookies.put(cookieName, value);
                }
            }
        });
        return cookies;
    }

    /**
     * Reads the player response of the page, tolerating property and whitespace variations.
     */
    @Nonnull
    static JsonObject extractPlayerResponse(@Nonnull final String html) {
        final List<JsonObject> playerResponses = extractObjects(html, INITIAL_PLAYER_RESPONSE);
        if (!playerResponses.isEmpty()) {
            return playerResponses.get(0);
        }
        final String name = "ytInitialPlayerResponse";
        int from = 0;
        while (true) {
            final int found = html.indexOf(name, from);
            if (found < 0) {
                return new JsonObject();
            }
            from = found + name.length();
            int position = html.startsWith("\"]", from) ? from + 2 : from;
            while (position < html.length() && Character.isWhitespace(html.charAt(position))) {
                position++;
            }
            if (position >= html.length() || html.charAt(position) != '=') {
                continue;
            }
            position++;
            while (position < html.length() && Character.isWhitespace(html.charAt(position))) {
                position++;
            }
            if (position >= html.length() || html.charAt(position) != '{') {
                continue;
            }
            final int end = findEndOfObject(html, position);
            if (end < 0) {
                continue;
            }
            try {
                return JsonParser.object().from(html.substring(position, end + 1));
            } catch (final JsonParserException ignored) {
                // Something else which looks like it, the next one may be it
            }
        }
    }

    /**
     * Reads the objects which follow a text in a page, by finding where each one ends, as they
     * are followed by more code.
     */
    @Nonnull
    static List<JsonObject> extractObjects(@Nonnull final String html,
                                           @Nonnull final String prefix) {
        final List<JsonObject> objects = new ArrayList<>();
        int from = 0;
        while (true) {
            final int found = html.indexOf(prefix, from);
            if (found < 0) {
                return objects;
            }
            int start = found + prefix.length();
            from = start;
            while (start < html.length() && Character.isWhitespace(html.charAt(start))) {
                start++;
            }
            if (start >= html.length() || html.charAt(start) != '{') {
                continue;
            }

            final int end = findEndOfObject(html, start);
            if (end < 0) {
                return objects;
            }
            try {
                objects.add(JsonParser.object().from(html.substring(start, end + 1)));
            } catch (final JsonParserException ignored) {
                // Something else which looks like it, the next one may be it
            }
            from = end + 1;
        }
    }

    /** @return the position of the brace which closes the object, or -1 if it is not closed */
    static int findEndOfObject(@Nonnull final String text, final int start) {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < text.length(); i++) {
            final char c = text.charAt(i);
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
                    return i;
                }
            }
        }
        return -1;
    }
}
