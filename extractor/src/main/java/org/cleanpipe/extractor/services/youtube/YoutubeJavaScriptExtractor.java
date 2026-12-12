package org.cleanpipe.extractor.services.youtube;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.cleanpipe.extractor.NewPipe;
import org.cleanpipe.extractor.exceptions.ParsingException;
import org.cleanpipe.extractor.localization.Localization;
import org.cleanpipe.extractor.utils.Parser;

import javax.annotation.Nonnull;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The extractor of YouTube's base JavaScript player file.
 *
 * <p>
 * This class handles fetching of this base JavaScript player file in order to allow other classes
 * to extract the needed data.
 * </p>
 *
 * <p>
 * It will try to get the player URL from YouTube's IFrame resource first, and from a YouTube embed
 * watch page as a fallback.
 * </p>
 */
final class YoutubeJavaScriptExtractor {

    private static final String HTTPS = "https:";
    private static final String BASE_JS_PLAYER_URL_FORMAT =
            "https://www.youtube.com/s/player/%s/player_ias.vflset/en_GB/base.js";
    private static final Pattern IFRAME_RES_JS_BASE_PLAYER_HASH_PATTERN = Pattern.compile(
            "player\\\\/([a-z0-9]{8})\\\\/");
    private static final Pattern EMBEDDED_WATCH_PAGE_JS_BASE_PLAYER_URL_PATTERN = Pattern.compile(
            "\"jsUrl\":\"(/s/player/[A-Za-z0-9]+/player_ias\\.vflset/[A-Za-z_-]+/base\\.js)\"");
    private static final Pattern SAFE_VIDEO_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{0,64}$");

    private YoutubeJavaScriptExtractor() {
    }

    /**
     * The JavaScript base player file, and the address it was fetched from, so that a caller can
     * later tell whether the file it keeps is still the one YouTube serves without downloading it
     * again: a player file does not change while its address stays the same.
     */
    static final class PlayerFile {
        private final String url;
        private final String code;

        PlayerFile(@Nonnull final String url, @Nonnull final String code) {
            this.url = url;
            this.code = code;
        }

        @Nonnull
        String url() {
            return url;
        }

        @Nonnull
        String code() {
            return code;
        }
    }

    /**
     * Extracts the JavaScript base player file together with the address it was fetched from.
     *
     * @param videoId the video ID used to get the JavaScript base player file (an empty one can be
     *                passed, even it is not recommend in order to spoof better official YouTube
     *                clients)
     * @return the JavaScript base player file and its address
     * @throws ParsingException if the extraction of the file failed
     */
    @Nonnull
    static PlayerFile extractJavaScriptPlayer(@Nonnull final String videoId)
            throws ParsingException {
        final String playerJsUrl = YoutubeJavaScriptExtractor.extractJavaScriptPlayerUrl(videoId);
        return new PlayerFile(playerJsUrl, downloadJavaScriptCode(playerJsUrl));
    }

    /**
     * Extracts the JavaScript base player file.
     *
     * @param videoId the video ID used to get the JavaScript base player file (an empty one can be
     *                passed, even it is not recommend in order to spoof better official YouTube
     *                clients)
     * @return the whole JavaScript base player file as a string
     * @throws ParsingException if the extraction of the file failed
     */
    @Nonnull
    static String extractJavaScriptPlayerCode(@Nonnull final String videoId)
            throws ParsingException {
        return extractJavaScriptPlayer(videoId).code();
    }

    /**
     * Finds the address of the JavaScript base player which YouTube currently serves, without
     * downloading it.
     *
     * @param videoId the video ID used to find it if the IFrame resource does not tell
     * @return the full address of the JavaScript base player file
     * @throws ParsingException if it could not be found
     */
    @Nonnull
    static String extractJavaScriptPlayerUrl(@Nonnull final String videoId)
            throws ParsingException {
        String url;
        try {
            url = extractJavaScriptUrlWithIframeResource();
        } catch (final ParsingException e) {
            url = extractJavaScriptUrlWithEmbedWatchPage(videoId);
        }
        final String playerJsUrl = cleanJavaScriptUrl(url);
        validateTrustedPlayerUrl(playerJsUrl);
        return playerJsUrl;
    }

    private static void validateTrustedPlayerUrl(@Nonnull final String playerJsUrl)
            throws ParsingException {
        final URL parsed;
        try {
            parsed = new URL(playerJsUrl);
        } catch (final MalformedURLException exception) {
            throw new ParsingException("The extracted and built JavaScript URL is invalid",
                    exception);
        }
        final String protocol = parsed.getProtocol() == null
                ? ""
                : parsed.getProtocol().toLowerCase(Locale.ROOT);
        final String host = parsed.getHost() == null
                ? ""
                : parsed.getHost().toLowerCase(Locale.ROOT);
        final boolean trustedHost = "youtube.com".equals(host)
                || host.endsWith(".youtube.com")
                || "ytimg.com".equals(host)
                || host.endsWith(".ytimg.com");
        if (!"https".equals(protocol) || !trustedHost || parsed.getUserInfo() != null) {
            throw new ParsingException(
                    "Rejected JavaScript player URL outside YouTube HTTPS origins");
        }
    }

    @Nonnull
    static String extractJavaScriptUrlWithIframeResource() throws ParsingException {
        final String iframeUrl;
        final String iframeContent;
        try {
            iframeUrl = "https://www.youtube.com/iframe_api";
            iframeContent = NewPipe.getDownloader()
                    .get(iframeUrl, Localization.DEFAULT)
                    .responseBody();
        } catch (final Exception e) {
            throw new ParsingException("Could not fetch IFrame resource", e);
        }

        try {
            final String hash = Parser.matchGroup1(
                    IFRAME_RES_JS_BASE_PLAYER_HASH_PATTERN, iframeContent);
            return String.format(BASE_JS_PLAYER_URL_FORMAT, hash);
        } catch (final Parser.RegexException e) {
            throw new ParsingException(
                    "IFrame resource didn't provide JavaScript base player's hash", e);
        }
    }

    @Nonnull
    static String extractJavaScriptUrlWithEmbedWatchPage(@Nonnull final String videoId)
            throws ParsingException {
        if (!SAFE_VIDEO_ID_PATTERN.matcher(videoId).matches()) {
            throw new ParsingException("Invalid video ID for embed page lookup");
        }
        final String embedUrl;
        final String embedPageContent;
        try {
            embedUrl = "https://www.youtube.com/embed/" + videoId;
            embedPageContent = NewPipe.getDownloader()
                    .get(embedUrl, Localization.DEFAULT)
                    .responseBody();
        } catch (final Exception e) {
            throw new ParsingException("Could not fetch embedded watch page", e);
        }

        // Parse HTML response with jsoup and look at script elements first
        final Document doc = Jsoup.parse(embedPageContent);
        final Elements elems = doc.select("script[src]");
        for (final Element elem : elems) {
            // Script URLs should be relative and not absolute
            final String playerUrl = elem.attr("src");
            if (playerUrl.contains("base.js")) {
                return playerUrl;
            }
        }

        // Use regexes to match the URL in an embedded script of the HTML page
        try {
            return Parser.matchGroup1(
                    EMBEDDED_WATCH_PAGE_JS_BASE_PLAYER_URL_PATTERN, embedPageContent);
        } catch (final Parser.RegexException e) {
            throw new ParsingException(
                    "Embedded watch page didn't provide JavaScript base player's URL", e);
        }
    }

    @Nonnull
    private static String cleanJavaScriptUrl(@Nonnull final String javaScriptPlayerUrl) {
        if (javaScriptPlayerUrl.startsWith("//")) {
            // https part has to be added manually if the URL is protocol-relative
            return HTTPS + javaScriptPlayerUrl;
        } else if (javaScriptPlayerUrl.startsWith("/")) {
            // https://www.youtube.com part has to be added manually if the URL is relative to
            // YouTube's domain
            return HTTPS + "//www.youtube.com" + javaScriptPlayerUrl;
        } else {
            return javaScriptPlayerUrl;
        }
    }

    @Nonnull
    static String downloadJavaScriptCode(@Nonnull final String javaScriptPlayerUrl)
            throws ParsingException {
        try {
            return NewPipe.getDownloader()
                    .get(javaScriptPlayerUrl, Localization.DEFAULT)
                    .responseBody();
        } catch (final Exception e) {
            throw new ParsingException("Could not get JavaScript base player's code", e);
        }
    }
}
