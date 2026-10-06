package org.schabi.newpipe.extractor.services.youtube;

import org.schabi.newpipe.extractor.localization.Localization;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.ANDROID_USER_AGENT;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_USER_AGENT;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.IOS_CLIENT_VERSION;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.IOS_DEVICE_MODEL;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.IOS_USER_AGENT_OS_VERSION;

/**
 * The InnerTube clients which can be asked for the {@code player} response of a video, and from
 * which streams are extracted.
 *
 * <p>
 * All of them work without signing in and return streaming URLs which can be used as they are:
 * there is no signature to decipher and no {@code n} parameter to transform, so none of them needs
 * the JavaScript player. The {@code WEB}, {@code MWEB} and TV clients are not in this list because
 * YouTube refuses to serve them without proof of origin ({@code poToken}) or a signed-in user.
 * </p>
 *
 * <p>
 * The order of {@link #DEFAULT_CHAIN} is the order in which they are tried. A client is only
 * replaced by the next one when it fails in a way which another client might not, see
 * {@link YoutubeStreamHelper#getPlayerResponse}.
 * </p>
 */
public enum YoutubePlayerClient {

    /**
     * The visionOS app. Its streams are the best ones: no throttling, and an HLS manifest for
     * live streams. It does not return muxed streams.
     */
    VISIONOS(ClientsConstants.VISIONOS_CLIENT_NAME, InnertubeClientRequestInfo::ofVisionOsClient,
            YoutubeParsingHelper::getVisionOsUserAgent, true),

    /**
     * The iOS app. It returns an HLS manifest for live streams like the visionOS one.
     */
    IOS(ClientsConstants.IOS_CLIENT_NAME, InnertubeClientRequestInfo::ofIosClient,
            localization -> "com.google.ios.youtube/" + IOS_CLIENT_VERSION + " ("
                    + IOS_DEVICE_MODEL + "; U; CPU iOS " + IOS_USER_AGENT_OS_VERSION
                    + " like Mac OS X;)",
            true),

    /**
     * The Android app on a VR headset. It is the fallback with the fewest restrictions on
     * videos, but its muxed streams are refused by the servers (HTTP 403), so they are dropped.
     */
    ANDROID_VR(ClientsConstants.ANDROID_VR_CLIENT_NAME,
            InnertubeClientRequestInfo::ofAndroidVrClient,
            localization -> ANDROID_VR_USER_AGENT, false),

    /**
     * The Android app. It does not return an HLS manifest, so it cannot play live streams.
     */
    ANDROID(ClientsConstants.ANDROID_CLIENT_NAME, InnertubeClientRequestInfo::ofAndroidClient,
            localization -> ANDROID_USER_AGENT, true);

    /**
     * The clients in the order in which they are tried.
     */
    public static final List<YoutubePlayerClient> DEFAULT_CHAIN =
            List.of(VISIONOS, IOS, ANDROID_VR, ANDROID);

    @Nonnull
    private final String clientName;
    @Nonnull
    private final Supplier<InnertubeClientRequestInfo> requestInfoFactory;
    @Nonnull
    private final Function<Localization, String> userAgentFactory;
    private final boolean muxedFormatsUsable;
    @Nonnull
    private final Pattern streamingUrlPattern;

    YoutubePlayerClient(@Nonnull final String clientName,
                        @Nonnull final Supplier<InnertubeClientRequestInfo> requestInfoFactory,
                        @Nonnull final Function<Localization, String> userAgentFactory,
                        final boolean muxedFormatsUsable) {
        this.clientName = clientName;
        this.requestInfoFactory = requestInfoFactory;
        this.userAgentFactory = userAgentFactory;
        this.muxedFormatsUsable = muxedFormatsUsable;
        // The client name is in the "c" parameter of its streaming URLs, which can be followed by
        // other parameters. "ANDROID" must not match the "ANDROID_VR" ones.
        this.streamingUrlPattern = Pattern.compile("[?&]c=" + Pattern.quote(clientName)
                + "(?:&|$)");
    }

    /**
     * @return the name of the client as sent to and returned by YouTube
     */
    @Nonnull
    public String getClientName() {
        return clientName;
    }

    /**
     * @param localization the localization of the request, or {@code null} for the default one
     * @return the {@code User-Agent} of the official app, with which requests to YouTube and to
     * the streaming URLs of this client should be made
     */
    @Nonnull
    public String getUserAgent(@Nullable final Localization localization) {
        return userAgentFactory.apply(localization);
    }

    /**
     * @return a new, independent description of the client to put in the request context
     */
    @Nonnull
    InnertubeClientRequestInfo createRequestInfo() {
        return requestInfoFactory.get();
    }

    /**
     * @return whether the muxed (video and audio in one) streams of this client can be used,
     * which is not the case if YouTube returns them but refuses to serve them
     */
    boolean areMuxedFormatsUsable() {
        return muxedFormatsUsable;
    }

    /**
     * Gets the client which a streaming URL was made for.
     *
     * @param streamingUrl a streaming URL returned in a {@code player} response
     * @return the client of the URL, or an empty {@link Optional} if it is not one of these
     */
    @Nonnull
    public static Optional<YoutubePlayerClient> ofStreamingUrl(
            @Nonnull final String streamingUrl) {
        for (final YoutubePlayerClient client : values()) {
            if (client.streamingUrlPattern.matcher(streamingUrl).find()) {
                return Optional.of(client);
            }
        }
        return Optional.empty();
    }
}
