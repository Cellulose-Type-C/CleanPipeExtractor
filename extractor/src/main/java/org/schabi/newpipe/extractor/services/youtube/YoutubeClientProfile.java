package org.schabi.newpipe.extractor.services.youtube;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Optional;

/**
 * What describes a {@link YoutubePlayerClient} to YouTube, and goes out of date: the version of the
 * app, and the device and system it claims to run on. The values which are built into the
 * extractor can be replaced without releasing a new version, see {@link YoutubeRemoteConfig}.
 *
 * @param clientVersion      the version of the app
 * @param deviceModel        the model of the device, or {@code null} if it is not sent
 * @param osVersion          the version of the system, or {@code null} if the client has none
 * @param androidSdkVersion  the SDK version of Android, or {@code -1} if it is not Android
 * @param userAgent          the {@code User-Agent} to use, or {@code null} to build it from the
 *                           other values like the official app does
 * @param muxedFormatsUsable whether the muxed (video and audio in one) streams of the client can
 *                           be used, which is not the case if YouTube returns them but refuses to
 *                           serve them
 */
record YoutubeClientProfile(@Nonnull String clientVersion,
                            @Nullable String deviceModel,
                            @Nullable String osVersion,
                            int androidSdkVersion,
                            @Nullable String userAgent,
                            boolean muxedFormatsUsable) {

    /**
     * Values to replace those of a profile, of which the ones which are {@code null} are not
     * replaced.
     *
     * @param clientVersion      see {@link YoutubeClientProfile#clientVersion()}
     * @param deviceModel        see {@link YoutubeClientProfile#deviceModel()}
     * @param osVersion          see {@link YoutubeClientProfile#osVersion()}
     * @param androidSdkVersion  see {@link YoutubeClientProfile#androidSdkVersion()}
     * @param userAgent          see {@link YoutubeClientProfile#userAgent()}
     * @param muxedFormatsUsable see {@link YoutubeClientProfile#muxedFormatsUsable()}
     */
    record Override(@Nullable String clientVersion,
                    @Nullable String deviceModel,
                    @Nullable String osVersion,
                    @Nullable Integer androidSdkVersion,
                    @Nullable String userAgent,
                    @Nullable Boolean muxedFormatsUsable) {
    }

    @Nonnull
    YoutubeClientProfile with(@Nonnull final Override override) {
        return new YoutubeClientProfile(
                Optional.ofNullable(override.clientVersion()).orElse(clientVersion),
                Optional.ofNullable(override.deviceModel()).orElse(deviceModel),
                Optional.ofNullable(override.osVersion()).orElse(osVersion),
                Optional.ofNullable(override.androidSdkVersion()).orElse(androidSdkVersion),
                Optional.ofNullable(override.userAgent()).orElse(userAgent),
                Optional.ofNullable(override.muxedFormatsUsable()).orElse(muxedFormatsUsable));
    }
}
