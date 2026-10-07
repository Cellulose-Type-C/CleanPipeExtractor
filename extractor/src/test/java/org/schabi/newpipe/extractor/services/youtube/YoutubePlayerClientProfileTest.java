package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.localization.Localization;

/**
 * Pins what is sent for each player client by default, as these values are copied from the
 * official apps and a typo makes YouTube refuse the client.
 */
class YoutubePlayerClientProfileTest {

    @Test
    void visionOsUserAgent() {
        assertEquals("com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 "
                        + "like Mac OS X; GB)",
                YoutubePlayerClient.VISIONOS.getUserAgent(null));
        assertEquals("com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 "
                        + "like Mac OS X; DE)",
                YoutubePlayerClient.VISIONOS.getUserAgent(new Localization("de", "DE")));
    }

    @Test
    void visionOsUserAgentOfTheParsingHelperIsTheSame() {
        assertEquals(YoutubePlayerClient.VISIONOS.getUserAgent(Localization.DEFAULT),
                YoutubeParsingHelper.getVisionOsUserAgent(Localization.DEFAULT));
    }

    @Test
    void iosUserAgent() {
        assertEquals("com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS "
                + "X;)", YoutubePlayerClient.IOS.getUserAgent(null));
    }

    @Test
    void androidVrUserAgent() {
        assertEquals("com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; "
                        + "eureka-user Build/SQ3A.220605.009.A1) gzip",
                YoutubePlayerClient.ANDROID_VR.getUserAgent(null));
    }

    @Test
    void androidUserAgent() {
        assertEquals("com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip",
                YoutubePlayerClient.ANDROID.getUserAgent(null));
    }

    @Test
    void visionOsRequestInfo() {
        final InnertubeClientRequestInfo info = YoutubePlayerClient.VISIONOS.createRequestInfo();

        assertEquals("VISIONOS", info.clientInfo.clientName);
        assertEquals("1.04", info.clientInfo.clientVersion);
        assertEquals("101", info.clientInfo.clientId);
        assertEquals("WATCH", info.clientInfo.clientScreen);
        assertEquals("MOBILE", info.deviceInfo.platform);
        assertEquals("Apple", info.deviceInfo.deviceMake);
        assertEquals("RealityDevice17,1", info.deviceInfo.deviceModel);
        assertEquals("visionOS", info.deviceInfo.osName);
        assertEquals("26.6.0.23O770", info.deviceInfo.osVersion);
        assertEquals(-1, info.deviceInfo.androidSdkVersion);
    }

    @Test
    void iosRequestInfo() {
        final InnertubeClientRequestInfo info = YoutubePlayerClient.IOS.createRequestInfo();

        assertEquals("IOS", info.clientInfo.clientName);
        assertEquals("20.10.4", info.clientInfo.clientVersion);
        assertEquals("5", info.clientInfo.clientId);
        assertNull(info.clientInfo.clientScreen);
        assertEquals("Apple", info.deviceInfo.deviceMake);
        assertEquals("iPhone16,2", info.deviceInfo.deviceModel);
        assertEquals("iPhone", info.deviceInfo.osName);
        assertEquals("18.3.2.22D82", info.deviceInfo.osVersion);
    }

    @Test
    void androidVrRequestInfo() {
        final InnertubeClientRequestInfo info = YoutubePlayerClient.ANDROID_VR.createRequestInfo();

        assertEquals("ANDROID_VR", info.clientInfo.clientName);
        assertEquals("1.65.10", info.clientInfo.clientVersion);
        assertEquals("28", info.clientInfo.clientId);
        assertEquals("Oculus", info.deviceInfo.deviceMake);
        assertEquals("Quest 3", info.deviceInfo.deviceModel);
        assertEquals("Android", info.deviceInfo.osName);
        assertEquals("12L", info.deviceInfo.osVersion);
        assertEquals(32, info.deviceInfo.androidSdkVersion);
    }

    @Test
    void androidRequestInfo() {
        final InnertubeClientRequestInfo info = YoutubePlayerClient.ANDROID.createRequestInfo();

        assertEquals("ANDROID", info.clientInfo.clientName);
        assertEquals("20.10.38", info.clientInfo.clientVersion);
        assertEquals("3", info.clientInfo.clientId);
        assertNull(info.deviceInfo.deviceMake);
        assertNull(info.deviceInfo.deviceModel);
        assertEquals("Android", info.deviceInfo.osName);
        assertEquals("11", info.deviceInfo.osVersion);
        assertEquals(30, info.deviceInfo.androidSdkVersion);
    }

    @Test
    void publicFactoriesGiveTheSameAsTheClients() {
        assertEquals(YoutubePlayerClient.VISIONOS.createRequestInfo().clientInfo.clientVersion,
                InnertubeClientRequestInfo.ofVisionOsClient().clientInfo.clientVersion);
        assertEquals(YoutubePlayerClient.IOS.createRequestInfo().deviceInfo.deviceModel,
                InnertubeClientRequestInfo.ofIosClient().deviceInfo.deviceModel);
    }
}
