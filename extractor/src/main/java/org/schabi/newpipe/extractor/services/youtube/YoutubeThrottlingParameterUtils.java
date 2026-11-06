package org.schabi.newpipe.extractor.services.youtube;

import org.schabi.newpipe.extractor.utils.Parser;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.regex.Pattern;

/**
 * Utility class to check if a streaming URL has the throttling parameter, which is solved by
 * {@link YoutubeChallengeSolver}.
 */
final class YoutubeThrottlingParameterUtils {

    // NOTE: When changing this you should also change the quick exit/shortcut
    // in getThrottlingParameterFromStreamingUrl
    private static final Pattern THROTTLING_PARAM_PATTERN = Pattern.compile("[&?]n=([^&]+)");

    private YoutubeThrottlingParameterUtils() {
    }

    /**
     * Get the throttling parameter of a streaming URL if it exists.
     *
     * @param streamingUrl a streaming URL
     * @return the throttling parameter of the streaming URL or {@code null} if no parameter has
     * been found
     */
    @Nullable
    static String getThrottlingParameterFromStreamingUrl(@Nonnull final String streamingUrl) {
        // Do a quick check if the n parameter is even present, if not abort
        // This improves performance by 60-900x
        if (!streamingUrl.contains("&n=") && !streamingUrl.contains("?n=")) {
            return null;
        }
        try {
            return Parser.matchGroup1(THROTTLING_PARAM_PATTERN, streamingUrl);
        } catch (final Parser.RegexException e) {
            // If the throttling parameter could not be parsed from the URL, it means that there is
            // no throttling parameter
            // Return null in this case
            return null;
        }
    }
    /** Replace only the n query value, leaving the path and other query values unchanged. */
    @Nonnull
    static String replaceThrottlingParameter(@Nonnull final String streamingUrl,
                                             @Nonnull final String solved) {
        final java.util.regex.Matcher matcher = THROTTLING_PARAM_PATTERN.matcher(streamingUrl);
        if (!matcher.find()) {
            return streamingUrl;
        }
        return streamingUrl.substring(0, matcher.start(1)) + solved
                + streamingUrl.substring(matcher.end(1));
    }

}
