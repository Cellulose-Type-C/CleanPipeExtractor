package org.schabi.newpipe.extractor.services.youtube;

import org.schabi.newpipe.extractor.localization.Localization;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.ANDROID_CLIENT_VERSION;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.ANDROID_OS_VERSION;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.ANDROID_SDK_VERSION;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_BUILD;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_CLIENT_VERSION;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_DEVICE_MODEL;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_OS_VERSION;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_SDK_VERSION;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.IOS_CLIENT_VERSION;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.IOS_DEVICE_MODEL;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.IOS_OS_VERSION;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.VISIONOS_CLIENT_VERSION;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.VISIONOS_DEVICE_MODEL;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.TV_DOWNGRADED_CLIENT_VERSION;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.TV_DOWNGRADED_USER_AGENT;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.VISIONOS_VERSION;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.WEB_EMBEDDED_CLIENT_VERSION;
import static org.schabi.newpipe.extractor.services.youtube.ClientsConstants.WEB_EMBEDDED_EMBED_URL;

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
 * The order of {@link #DEFAULT_CHAIN} is the order in which they are tried, unless a
 * {@link YoutubeRemoteConfig} says otherwise, see {@link #getChain()}. A client is only replaced by
 * the next one when it fails in a way which another client might not, see
 * {@link YoutubeStreamHelper#getPlayerResponse}.
 * </p>
 *
 * <p>
 * What is sent for a client, such as its version, can also be replaced by a
 * {@link YoutubeRemoteConfig}, as YouTube eventually refuses the versions of old apps.
 * </p>
 */
public enum YoutubePlayerClient {

    /**
     * The visionOS app. Its streams are the best ones: no throttling, and an HLS manifest for
     * live streams. It does not return muxed streams.
     */
    VISIONOS(ClientsConstants.VISIONOS_CLIENT_NAME,
            new YoutubeClientProfile(VISIONOS_CLIENT_VERSION, VISIONOS_DEVICE_MODEL,
                    VISIONOS_VERSION, -1, null, true),
            InnertubeClientRequestInfo::ofVisionOsClient,
            (profile, localization) -> "com.google.visionos.youtube/" + profile.clientVersion()
                    + "(" + profile.deviceModel() + "; U; CPU visionOS "
                    + underscored(profile.osVersion()) + " like Mac OS X; "
                    + (localization != null ? localization : Localization.DEFAULT).getCountryCode()
                    + ")",
            Traits.MOBILE),

    /**
     * The iOS app. It returns an HLS manifest for live streams like the visionOS one.
     */
    IOS(ClientsConstants.IOS_CLIENT_NAME,
            new YoutubeClientProfile(IOS_CLIENT_VERSION, IOS_DEVICE_MODEL, IOS_OS_VERSION, -1,
                    null, true),
            InnertubeClientRequestInfo::ofIosClient,
            (profile, localization) -> "com.google.ios.youtube/" + profile.clientVersion() + " ("
                    + profile.deviceModel() + "; U; CPU iOS " + underscored(profile.osVersion())
                    + " like Mac OS X;)",
            Traits.MOBILE),

    /**
     * The Android app on a VR headset. It is the fallback with the fewest restrictions on
     * videos, but its muxed streams are refused by the servers (HTTP 403), so they are dropped.
     */
    ANDROID_VR(ClientsConstants.ANDROID_VR_CLIENT_NAME,
            new YoutubeClientProfile(ANDROID_VR_CLIENT_VERSION, ANDROID_VR_DEVICE_MODEL,
                    ANDROID_VR_OS_VERSION, ANDROID_VR_SDK_VERSION, null, false),
            InnertubeClientRequestInfo::ofAndroidVrClient,
            (profile, localization) -> "com.google.android.apps.youtube.vr.oculus/"
                    + profile.clientVersion() + " (Linux; U; Android " + profile.osVersion()
                    + "; " + ANDROID_VR_BUILD + ") gzip",
            Traits.MOBILE),

    /**
     * The Android app. It does not return an HLS manifest, so it cannot play live streams.
     */
    ANDROID(ClientsConstants.ANDROID_CLIENT_NAME,
            new YoutubeClientProfile(ANDROID_CLIENT_VERSION, null, ANDROID_OS_VERSION,
                    ANDROID_SDK_VERSION, null, true),
            InnertubeClientRequestInfo::ofAndroidClient,
            (profile, localization) -> "com.google.android.youtube/" + profile.clientVersion()
                    + " (Linux; U; Android " + profile.osVersion() + ") gzip",
            Traits.MOBILE),

    /**
     * The player which other websites embed. It is allowed to play many videos which the website
     * is not, and it takes an account, so it is the first one to be tried for a signed in user
     * after the clients above refused a video, for instance an age restricted one. Its streams
     * need the JavaScript player, see {@link YoutubeJavaScriptRuntime}.
     */
    WEB_EMBEDDED(ClientsConstants.WEB_EMBEDDED_CLIENT_NAME,
            new YoutubeClientProfile(WEB_EMBEDDED_CLIENT_VERSION, null, null, -1, null, true),
            InnertubeClientRequestInfo::ofWebEmbeddedClient,
            // The one of the browser, which is not sent
            (profile, localization) -> "",
            new Traits(true, true, WEB_EMBEDDED_EMBED_URL, true)),

    /**
     * The YouTube app of the televisions, in the version which still has streams which can be
     * downloaded. It takes an account too, and also needs the JavaScript player.
     */
    TV_DOWNGRADED(ClientsConstants.TV_CLIENT_NAME,
            new YoutubeClientProfile(TV_DOWNGRADED_CLIENT_VERSION, null, null, -1, null, true),
            profile -> InnertubeClientRequestInfo.ofTvDowngradedClient(profile,
                    profile.userAgent() != null ? profile.userAgent()
                            : TV_DOWNGRADED_USER_AGENT),
            (profile, localization) -> TV_DOWNGRADED_USER_AGENT,
            new Traits(true, true, null, false));

    /**
     * The clients which work without an account, in the order in which they are tried.
     */
    public static final List<YoutubePlayerClient> DEFAULT_CHAIN =
            List.of(VISIONOS, IOS, ANDROID_VR, ANDROID);

    /**
     * The clients which take an account, in the order in which they are tried for a signed in
     * user after those of {@link #DEFAULT_CHAIN} refused the video.
     */
    public static final List<YoutubePlayerClient> DEFAULT_ACCOUNT_CHAIN =
            List.of(WEB_EMBEDDED, TV_DOWNGRADED);

    /**
     * What sets a client apart from the others, apart from its values.
     *
     * @param requiresAccount    whether it only works for a signed in user, and is only asked for
     *                           one
     * @param requiresJavaScript whether its streaming URLs have challenges which are solved with
     *                           the JavaScript player
     * @param embedUrl           the page which the video is said to be embedded in, or
     *                           {@code null} if it is not an embedded player
     * @param browserUserAgent   whether it is a browser, which uses the user agent which the
     *                           requests of the application have, and not one of its own
     */
    private record Traits(boolean requiresAccount, boolean requiresJavaScript,
                          @Nullable String embedUrl, boolean browserUserAgent) {
        static final Traits MOBILE = new Traits(false, false, null, false);
    }

    /**
     * The first three numbers of the version of a system, which is how it is written in a
     * {@code User-Agent}: {@code 18.3.2.22D82} is {@code 18_3_2}.
     */
    private static final Pattern LEADING_VERSION_NUMBERS = Pattern.compile("\\d+(?:\\.\\d+){0,2}");

    @Nonnull
    private final String clientName;
    @Nonnull
    private final YoutubeClientProfile defaultProfile;
    @Nonnull
    private final Function<YoutubeClientProfile, InnertubeClientRequestInfo> requestInfoFactory;
    @Nonnull
    private final BiFunction<YoutubeClientProfile, Localization, String> userAgentFactory;
    @Nonnull
    private final Pattern streamingUrlPattern;
    @Nonnull
    private final Traits traits;

    YoutubePlayerClient(
            @Nonnull final String clientName,
            @Nonnull final YoutubeClientProfile defaultProfile,
            @Nonnull final Function<YoutubeClientProfile, InnertubeClientRequestInfo>
                    requestInfoFactory,
            @Nonnull final BiFunction<YoutubeClientProfile, Localization, String>
                    userAgentFactory,
            @Nonnull final Traits traits) {
        this.clientName = clientName;
        this.traits = traits;
        this.defaultProfile = defaultProfile;
        this.requestInfoFactory = requestInfoFactory;
        this.userAgentFactory = userAgentFactory;
        // The client name is in the "c" parameter of its streaming URLs, which can be followed by
        // other parameters. "ANDROID" must not match the "ANDROID_VR" ones.
        this.streamingUrlPattern = Pattern.compile("[?&]c=" + Pattern.quote(clientName)
                + "(?:&|$)");
    }

    @Nonnull
    private static String underscored(@Nullable final String osVersion) {
        if (osVersion == null) {
            return "";
        }
        final Matcher matcher = LEADING_VERSION_NUMBERS.matcher(osVersion);
        return (matcher.lookingAt() ? matcher.group() : osVersion).replace('.', '_');
    }

    /**
     * @return the clients to request streams from, in the order in which they are tried
     */
    @Nonnull
    public static List<YoutubePlayerClient> getChain() {
        return YoutubeRemoteConfig.current().getChain().orElse(DEFAULT_CHAIN);
    }

    /**
     * @return the clients which take an account, in the order in which they are tried after the
     * others refused a video, which is empty if a {@link YoutubeRemoteConfig} switched them off
     */
    @Nonnull
    public static List<YoutubePlayerClient> getAccountChain() {
        return YoutubeRemoteConfig.current().getAccountChain().orElse(DEFAULT_ACCOUNT_CHAIN);
    }

    /**
     * @return whether the client only works for a signed in user, so it is not asked for the
     * others
     */
    public boolean requiresAccount() {
        return traits.requiresAccount();
    }

    /**
     * @return whether the streaming URLs of the client need the JavaScript player to be solved,
     * so it can only be used if the application gave the extractor a
     * {@link YoutubeJavaScriptRuntime}
     */
    public boolean requiresJavaScript() {
        return traits.requiresJavaScript();
    }

    /**
     * @return the page which the video is said to be embedded in, or {@code null} if the client
     * is not an embedded player
     */
    @Nullable
    String getEmbedUrl() {
        return traits.embedUrl();
    }

    /**
     * @return whether the client is a browser, whose streaming URLs are requested with the user
     * agent which the application uses for websites. Then {@link #getUserAgent} is not it.
     */
    public boolean usesBrowserUserAgent() {
        return traits.browserUserAgent();
    }

    /**
     * @return whether a {@link YoutubeRemoteConfig} sets the version of the client, which then
     * is used instead of the version which the client's page says, for the clients which have one
     */
    boolean isVersionSetRemotely() {
        return YoutubeRemoteConfig.current().getOverride(this)
                .map(override -> override.clientVersion() != null).orElse(false);
    }

    /**
     * @return what describes this client to YouTube: the built-in values, with those which a
     * {@link YoutubeRemoteConfig} replaces
     */
    @Nonnull
    YoutubeClientProfile getProfile() {
        return YoutubeRemoteConfig.current().getOverride(this)
                .map(defaultProfile::with)
                .orElse(defaultProfile);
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
        final YoutubeClientProfile profile = getProfile();
        return profile.userAgent() != null ? profile.userAgent()
                : userAgentFactory.apply(profile, localization);
    }

    /**
     * @return a new, independent description of the client to put in the request context
     */
    @Nonnull
    InnertubeClientRequestInfo createRequestInfo() {
        return requestInfoFactory.apply(getProfile());
    }

    /**
     * @return whether the muxed (video and audio in one) streams of this client can be used,
     * which is not the case if YouTube returns them but refuses to serve them
     */
    boolean areMuxedFormatsUsable() {
        return getProfile().muxedFormatsUsable();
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
