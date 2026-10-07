package org.schabi.newpipe.extractor.services.youtube;

final class ClientsConstants {
    private ClientsConstants() {
    }

    // Common client fields

    static final String DESKTOP_CLIENT_PLATFORM = "DESKTOP";
    static final String MOBILE_CLIENT_PLATFORM = "MOBILE";
    static final String WATCH_CLIENT_SCREEN = "WATCH";

    // WEB (YouTube desktop) client fields

    static final String WEB_CLIENT_ID = "1";
    static final String WEB_CLIENT_NAME = "WEB";
    /**
     * The client version for InnerTube requests with the {@code WEB} client, used as the last
     * fallback if the extraction of the real one failed.
     */
    static final String WEB_HARDCODED_CLIENT_VERSION = "2.20260805.01.00";

    // WEB_REMIX (YouTube Music) client fields

    static final String WEB_REMIX_CLIENT_ID = "67";
    static final String WEB_REMIX_CLIENT_NAME = "WEB_REMIX";
    static final String WEB_REMIX_HARDCODED_CLIENT_VERSION = "1.20260804.16.00";

    // WEB_MUSIC_ANALYTICS (YouTube charts)

    static final String WEB_MUSIC_ANALYTICS_CLIENT_ID = "31";
    static final String WEB_MUSIC_ANALYTICS_CLIENT_NAME = "WEB_MUSIC_ANALYTICS";
    static final String WEB_MUSIC_ANALYTICS_CLIENT_VERSION = "2.0";

    // visionOS client fields

    static final String VISIONOS_CLIENT_ID = "101";
    static final String VISIONOS_CLIENT_NAME = "VISIONOS";
    // See https://apps.apple.com/us/app/youtube-for-visionos/id6745572359 for the latest version
    static final String VISIONOS_CLIENT_VERSION = "1.04";
    // See https://theapplewiki.com/wiki/Apple_Vision_Pro_(M5)
    static final String VISIONOS_DEVICE_MODEL = "RealityDevice17,1";
    // See https://theapplewiki.com/wiki/Firmware/Apple_Vision/26.x
    static final String VISIONOS_VERSION = "26.6.0.23O770";

    // Fallback clients of the player response chain, see YoutubePlayerClient.
    // The versions and the devices are the ones of the official apps and need to be updated from
    // time to time, as YouTube eventually refuses outdated ones with an error saying that the
    // app needs to be updated.

    // iOS client fields

    static final String IOS_CLIENT_ID = "5";
    static final String IOS_CLIENT_NAME = "IOS";
    static final String IOS_CLIENT_VERSION = "20.10.4";
    static final String IOS_DEVICE_MODEL = "iPhone16,2";
    static final String IOS_OS_VERSION = "18.3.2.22D82";

    // Android VR client fields

    static final String ANDROID_VR_CLIENT_ID = "28";
    static final String ANDROID_VR_CLIENT_NAME = "ANDROID_VR";
    static final String ANDROID_VR_CLIENT_VERSION = "1.65.10";
    static final String ANDROID_VR_DEVICE_MAKE = "Oculus";
    static final String ANDROID_VR_DEVICE_MODEL = "Quest 3";
    static final String ANDROID_VR_OS_VERSION = "12L";
    static final int ANDROID_VR_SDK_VERSION = 32;
    static final String ANDROID_VR_BUILD = "eureka-user Build/SQ3A.220605.009.A1";

    // Android client fields

    static final String ANDROID_CLIENT_ID = "3";
    static final String ANDROID_CLIENT_NAME = "ANDROID";
    static final String ANDROID_CLIENT_VERSION = "20.10.38";
    static final String ANDROID_OS_VERSION = "11";
    static final int ANDROID_SDK_VERSION = 30;

    // Clients which take an account, and need the JavaScript player. They are only used after the
    // others refused a video, see YoutubePlayerClient. The versions are the ones of yt-dlp.

    // WEB_EMBEDDED_PLAYER client fields: the player which other sites embed

    static final String WEB_EMBEDDED_CLIENT_ID = "56";
    static final String WEB_EMBEDDED_CLIENT_NAME = "WEB_EMBEDDED_PLAYER";
    static final String WEB_EMBEDDED_CLIENT_VERSION = "2.20260708.00.00";
    /**
     * The page which the video is said to be embedded in, which can be any which is not one of
     * YouTube.
     */
    static final String WEB_EMBEDDED_EMBED_URL = "https://www.reddit.com/";

    // TVHTML5 client fields, in the older version which still gives streams which can be
    // downloaded, as the newest only gives streaming which needs SABR

    static final String TV_CLIENT_ID = "7";
    static final String TV_CLIENT_NAME = "TVHTML5";
    static final String TV_DOWNGRADED_CLIENT_VERSION = "5.20260707";
    static final String TV_DOWNGRADED_USER_AGENT =
            "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version";
}
