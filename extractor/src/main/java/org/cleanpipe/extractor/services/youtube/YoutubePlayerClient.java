package org.cleanpipe.extractor.services.youtube;

import org.cleanpipe.extractor.localization.Localization;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.cleanpipe.extractor.services.youtube.ClientsConstants.ANDROID_CLIENT_VERSION;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.ANDROID_OS_VERSION;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.ANDROID_SDK_VERSION;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_BUILD;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_CLIENT_VERSION;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_DEVICE_MODEL;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_OS_VERSION;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_SDK_VERSION;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.IOS_CLIENT_VERSION;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.IOS_DEVICE_MODEL;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.IOS_OS_VERSION;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.VISIONOS_CLIENT_VERSION;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.VISIONOS_DEVICE_MODEL;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.WEB_CREATOR_CLIENT_VERSION;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.WEB_CREATOR_USER_AGENT;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.VISIONOS_VERSION;

/**
 * The InnerTube clients which can be asked for the {@code player} response of a video, and from
 * which streams are extracted.
 *
 * <p>
 * The mobile clients work without signing in and return usable streaming URLs:
 * there is no signature to decipher and no {@code n} parameter to transform, so none of them needs
 * the JavaScript player. The signed-in clients below use the JavaScript
 * player. Safari uses HLS; Studio keeps only its combined 360p stream. Other browser formats
 * require proof of origin ({@code poToken}) or a transport which is not supported here.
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
     * Anonymous YouTube embedded player. Works without proof of origin on many videos and serves
     * as an extra fallback when mobile clients are refused, requiring only the JavaScript player
     * challenge solver.
     */
    WEB_EMBEDDED(ClientsConstants.WEB_EMBEDDED_CLIENT_NAME,
            new YoutubeClientProfile(ClientsConstants.WEB_EMBEDDED_CLIENT_VERSION,
                    null, null, -1, null, true),
            InnertubeClientRequestInfo::ofWebEmbeddedClient,
            (profile, localization) -> ClientsConstants.WEB_USER_AGENT,
            new Traits(false, true, null, false)),

    /**
     * Anonymous desktop web playback backed by proof-of-origin ({@code poToken}) and the
     * JavaScript player challenge solver. Used as a fallback when mobile clients are refused
     * (bot check, rate limit, or HTTP 403 on media URLs).
     */
    WEB(ClientsConstants.WEB_CLIENT_NAME,
            new YoutubeClientProfile(ClientsConstants.WEB_HARDCODED_CLIENT_VERSION,
                    null, null, -1, null, true),
            InnertubeClientRequestInfo::ofWebClient,
            (profile, localization) -> ClientsConstants.WEB_USER_AGENT,
            new Traits(false, true, null, false)),

    /**
     * Normal signed-in YouTube using Safari's browser identity. Only combined HLS streams are
     * offered; unavailable or rejected HLS falls back to Studio.
     */
    WEB_SAFARI(ClientsConstants.WEB_CLIENT_NAME,
            new YoutubeClientProfile(ClientsConstants.WEB_SAFARI_CLIENT_VERSION,
                    null, null, -1, null, true),
            profile -> InnertubeClientRequestInfo.ofWebSafariClient(profile,
                    profile.userAgent() != null ? profile.userAgent()
                            : ClientsConstants.WEB_SAFARI_USER_AGENT),
            (profile, localization) -> ClientsConstants.WEB_SAFARI_USER_AGENT,
            new Traits(true, true, "https://www.youtube.com", false)),

    /**
     * The working Studio fallback, used when normal signed-in HLS playback is unavailable.
     */
    WEB_CREATOR(ClientsConstants.WEB_CREATOR_CLIENT_NAME,
            new YoutubeClientProfile(WEB_CREATOR_CLIENT_VERSION, null, null, -1, null, true),
            profile -> InnertubeClientRequestInfo.ofWebCreatorClient(profile,
                    profile.userAgent() != null ? profile.userAgent()
                            : WEB_CREATOR_USER_AGENT),
            (profile, localization) -> WEB_CREATOR_USER_AGENT,
            new Traits(true, true, "https://studio.youtube.com", true));

    /**
     * The clients which work without an account, in the order in which they are tried.
     */
    public static final List<YoutubePlayerClient> DEFAULT_CHAIN =
            List.of(VISIONOS, IOS, ANDROID, ANDROID_VR, WEB_EMBEDDED, WEB);

    /**
     * The clients which take an account, in the order in which they are tried for a signed in
     * user after those of {@link #DEFAULT_CHAIN} refused the video.
     */
    public static final List<YoutubePlayerClient> DEFAULT_ACCOUNT_CHAIN =
            List.of(WEB_SAFARI, WEB_CREATOR);

    /**
     * What sets a client apart from the others, apart from its values.
     *
     * @param requiresAccount    whether it only works for a signed in user, and is only asked for
     *                           one
     * @param requiresJavaScript whether its streaming URLs have challenges which are solved with
     *                           the JavaScript player
     * @param configPageUrl      the page which gives the context which the client sends, for the
     *                           clients which take an account, or {@code null}
     * @param onlyMuxedFormats   whether only its streams with the video and the audio in one can
     *                           be played, as the others are refused without a proof of origin
     *                           ({@code poToken}) which the extractor does not have
     */
    private record Traits(boolean requiresAccount, boolean requiresJavaScript,
                          @Nullable String configPageUrl, boolean onlyMuxedFormats) {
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
        this.streamingUrlPattern = Pattern.compile("(?:[?&]c=|/c/)" + Pattern.quote(clientName)
                + "(?:[&/?]|$)");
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
     * @return the page which gives the context which the client sends, for the clients which take
     * an account
     */
    @Nonnull
    String getConfigPageUrl() {
        return traits.configPageUrl() == null ? "" : traits.configPageUrl();
    }

    /**
     * @return whether only the streams of the client with the video and the audio in one can be
     * played, so the others are not offered
     */
    boolean hasOnlyMuxedFormats() {
        return traits.onlyMuxedFormats();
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
        final boolean isHls = streamingUrl.contains(".m3u8")
                || streamingUrl.contains("manifest.googlevideo.com");
        for (final YoutubePlayerClient client : values()) {
            if (client == WEB_SAFARI) {
                continue;
            }
            if (client.streamingUrlPattern.matcher(streamingUrl).find()) {
                if (client == WEB && isHls && !streamingUrl.contains("pot=")) {
                    return Optional.of(WEB_SAFARI);
                }
                return Optional.of(client);
            }
        }
        // Only the browser Safari client plays HLS without a recognizable client parameter.
        // visionOS and iOS also return HLS manifests, but their URLs carry their client identity
        // (matched above), so an unattributed HLS URL here is genuinely Safari's.
        if (isHls) {
            return Optional.of(WEB_SAFARI);
        }
        return Optional.empty();
    }
}
