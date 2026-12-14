package org.cleanpipe.extractor.services.youtube;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import static org.cleanpipe.extractor.services.youtube.ClientsConstants.ANDROID_CLIENT_ID;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.ANDROID_CLIENT_NAME;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_CLIENT_ID;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_CLIENT_NAME;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.ANDROID_VR_DEVICE_MAKE;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.DESKTOP_CLIENT_PLATFORM;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.IOS_CLIENT_ID;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.IOS_CLIENT_NAME;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.MOBILE_CLIENT_PLATFORM;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.VISIONOS_CLIENT_ID;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.VISIONOS_CLIENT_NAME;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.WATCH_CLIENT_SCREEN;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.WEB_CREATOR_CLIENT_ID;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.WEB_CREATOR_CLIENT_NAME;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.WEB_CLIENT_ID;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.WEB_CLIENT_NAME;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.WEB_EMBEDDED_CLIENT_ID;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.WEB_EMBEDDED_CLIENT_NAME;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.WEB_HARDCODED_CLIENT_VERSION;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.WEB_MUSIC_ANALYTICS_CLIENT_ID;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.WEB_MUSIC_ANALYTICS_CLIENT_NAME;
import static org.cleanpipe.extractor.services.youtube.ClientsConstants.WEB_MUSIC_ANALYTICS_CLIENT_VERSION;

// TODO: add docs

public final class InnertubeClientRequestInfo {

    @Nonnull
    public ClientInfo clientInfo;
    @Nonnull
    public DeviceInfo deviceInfo;

    public static final class ClientInfo {

        @Nonnull
        public String clientName;
        @Nonnull
        public String clientVersion;
        @Nonnull
        public String clientId;
        @Nullable
        public String clientScreen;
        @Nullable
        public String visitorData;
        /**
         * The user agent which is sent in the context, which only some clients do.
         */
        @Nullable
        public String userAgent;

        private ClientInfo(@Nonnull final String clientName,
                           @Nonnull final String clientVersion,
                           @Nonnull final String clientId,
                           @Nullable final String clientScreen,
                           @Nullable final String visitorData) {
            this.clientName = clientName;
            this.clientVersion = clientVersion;
            this.clientId = clientId;
            this.clientScreen = clientScreen;
            this.visitorData = visitorData;
        }
    }

    public static final class DeviceInfo {

        @Nullable
        public String platform;
        @Nullable
        public String deviceMake;
        @Nullable
        public String deviceModel;
        @Nullable
        public String osName;
        @Nullable
        public String osVersion;
        public int androidSdkVersion;

        private DeviceInfo(@Nullable final String platform,
                           @Nullable final String deviceMake,
                           @Nullable final String deviceModel,
                           @Nullable final String osName,
                           @Nullable final String osVersion,
                           final int androidSdkVersion) {
            this.platform = platform;
            this.deviceMake = deviceMake;
            this.deviceModel = deviceModel;
            this.osName = osName;
            this.osVersion = osVersion;
            this.androidSdkVersion = androidSdkVersion;
        }
    }

    private InnertubeClientRequestInfo(@Nonnull final ClientInfo clientInfo,
                                       @Nonnull final DeviceInfo deviceInfo) {
        this.clientInfo = clientInfo;
        this.deviceInfo = deviceInfo;
    }

    @Nonnull
    public static InnertubeClientRequestInfo ofWebClient() {
        return new InnertubeClientRequestInfo(
                new InnertubeClientRequestInfo.ClientInfo(
                        WEB_CLIENT_NAME, WEB_HARDCODED_CLIENT_VERSION, WEB_CLIENT_ID,
                        WATCH_CLIENT_SCREEN, null),
                new InnertubeClientRequestInfo.DeviceInfo(DESKTOP_CLIENT_PLATFORM, null, null,
                        null, null, -1));
    }

    @Nonnull
    static InnertubeClientRequestInfo ofWebClient(@Nonnull final YoutubeClientProfile profile) {
        return new InnertubeClientRequestInfo(
                new InnertubeClientRequestInfo.ClientInfo(
                        WEB_CLIENT_NAME, profile.clientVersion(), WEB_CLIENT_ID,
                        WATCH_CLIENT_SCREEN, null),
                new InnertubeClientRequestInfo.DeviceInfo(DESKTOP_CLIENT_PLATFORM, null, null,
                        null, null, -1));
    }

    @Nonnull
    public static InnertubeClientRequestInfo ofWebEmbeddedClient() {
        return ofWebEmbeddedClient(YoutubePlayerClient.WEB_EMBEDDED.getProfile());
    }

    @Nonnull
    static InnertubeClientRequestInfo ofWebEmbeddedClient(
            @Nonnull final YoutubeClientProfile profile) {
        return new InnertubeClientRequestInfo(
                new InnertubeClientRequestInfo.ClientInfo(
                        WEB_EMBEDDED_CLIENT_NAME, profile.clientVersion(),
                        WEB_EMBEDDED_CLIENT_ID, null, null),
                new InnertubeClientRequestInfo.DeviceInfo(DESKTOP_CLIENT_PLATFORM, null, null,
                        null, null, -1));
    }

    @Nonnull
    public static InnertubeClientRequestInfo ofWebMusicAnalyticsChartsClient() {
        return new InnertubeClientRequestInfo(
                new InnertubeClientRequestInfo.ClientInfo(WEB_MUSIC_ANALYTICS_CLIENT_NAME,
                        WEB_MUSIC_ANALYTICS_CLIENT_VERSION, WEB_MUSIC_ANALYTICS_CLIENT_ID, null,
                        null),
                new InnertubeClientRequestInfo.DeviceInfo(null, null, null,
                        null, null, -1));
    }

    @Nonnull
    public static InnertubeClientRequestInfo ofVisionOsClient() {
        return ofVisionOsClient(YoutubePlayerClient.VISIONOS.getProfile());
    }

    @Nonnull
    static InnertubeClientRequestInfo ofVisionOsClient(
            @Nonnull final YoutubeClientProfile profile) {
        return new InnertubeClientRequestInfo(
                new InnertubeClientRequestInfo.ClientInfo(VISIONOS_CLIENT_NAME,
                        profile.clientVersion(), VISIONOS_CLIENT_ID, WATCH_CLIENT_SCREEN, null),
                new InnertubeClientRequestInfo.DeviceInfo(MOBILE_CLIENT_PLATFORM, "Apple",
                        profile.deviceModel(), "visionOS", profile.osVersion(), -1));
    }

    @Nonnull
    public static InnertubeClientRequestInfo ofIosClient() {
        return ofIosClient(YoutubePlayerClient.IOS.getProfile());
    }

    @Nonnull
    static InnertubeClientRequestInfo ofIosClient(@Nonnull final YoutubeClientProfile profile) {
        return new InnertubeClientRequestInfo(
                new InnertubeClientRequestInfo.ClientInfo(IOS_CLIENT_NAME,
                        profile.clientVersion(), IOS_CLIENT_ID, null, null),
                new InnertubeClientRequestInfo.DeviceInfo(MOBILE_CLIENT_PLATFORM, "Apple",
                        profile.deviceModel(), "iPhone", profile.osVersion(), -1));
    }

    @Nonnull
    public static InnertubeClientRequestInfo ofAndroidVrClient() {
        return ofAndroidVrClient(YoutubePlayerClient.ANDROID_VR.getProfile());
    }

    @Nonnull
    static InnertubeClientRequestInfo ofAndroidVrClient(
            @Nonnull final YoutubeClientProfile profile) {
        return new InnertubeClientRequestInfo(
                new InnertubeClientRequestInfo.ClientInfo(ANDROID_VR_CLIENT_NAME,
                        profile.clientVersion(), ANDROID_VR_CLIENT_ID, null, null),
                new InnertubeClientRequestInfo.DeviceInfo(MOBILE_CLIENT_PLATFORM,
                        ANDROID_VR_DEVICE_MAKE, profile.deviceModel(), "Android",
                        profile.osVersion(), profile.androidSdkVersion()));
    }

    @Nonnull
    public static InnertubeClientRequestInfo ofAndroidClient() {
        return ofAndroidClient(YoutubePlayerClient.ANDROID.getProfile());
    }

    @Nonnull
    static InnertubeClientRequestInfo ofAndroidClient(
            @Nonnull final YoutubeClientProfile profile) {
        return new InnertubeClientRequestInfo(
                new InnertubeClientRequestInfo.ClientInfo(ANDROID_CLIENT_NAME,
                        profile.clientVersion(), ANDROID_CLIENT_ID, null, null),
                new InnertubeClientRequestInfo.DeviceInfo(MOBILE_CLIENT_PLATFORM, null,
                        profile.deviceModel(), "Android", profile.osVersion(),
                        profile.androidSdkVersion()));
    }

    @Nonnull
    static InnertubeClientRequestInfo ofWebSafariClient(
            @Nonnull final YoutubeClientProfile profile,
            @Nonnull final String userAgent) {
        final InnertubeClientRequestInfo info = new InnertubeClientRequestInfo(
                new ClientInfo(WEB_CLIENT_NAME, profile.clientVersion(), WEB_CLIENT_ID,
                        null, null),
                new DeviceInfo(DESKTOP_CLIENT_PLATFORM, null, null, "Macintosh",
                        "10_15_7", -1));
        info.clientInfo.userAgent = userAgent;
        return info;
    }

    @Nonnull
    static InnertubeClientRequestInfo ofWebCreatorClient(
            @Nonnull final YoutubeClientProfile profile,
            @Nonnull final String userAgent) {
        final InnertubeClientRequestInfo info = new InnertubeClientRequestInfo(
                new InnertubeClientRequestInfo.ClientInfo(WEB_CREATOR_CLIENT_NAME,
                        profile.clientVersion(), WEB_CREATOR_CLIENT_ID, null, null),
                new InnertubeClientRequestInfo.DeviceInfo(null, null, null, null, null, -1));
        info.clientInfo.userAgent = userAgent;
        return info;
    }
}
