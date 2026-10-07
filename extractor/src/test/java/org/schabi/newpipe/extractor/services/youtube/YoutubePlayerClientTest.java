package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Optional;

class YoutubePlayerClientTest {

    @ParameterizedTest
    @EnumSource(YoutubePlayerClient.class)
    void streamingUrlOfAClientIsRecognizedAsItsOwn(final YoutubePlayerClient client) {
        final String name = client.getClientName();

        assertEquals(Optional.of(client), YoutubePlayerClient.ofStreamingUrl(
                "https://rr1---sn-x.googlevideo.com/videoplayback?expire=1&c=" + name
                        + "&cpn=abc"));
        // As the last parameter too
        assertEquals(Optional.of(client), YoutubePlayerClient.ofStreamingUrl(
                "https://rr1---sn-x.googlevideo.com/videoplayback?expire=1&c=" + name));
        // And as the first one
        assertEquals(Optional.of(client), YoutubePlayerClient.ofStreamingUrl(
                "https://rr1---sn-x.googlevideo.com/videoplayback?c=" + name + "&expire=1"));
    }

    @Test
    void androidIsNotConfusedWithAndroidVr() {
        assertEquals(Optional.of(YoutubePlayerClient.ANDROID_VR), YoutubePlayerClient
                .ofStreamingUrl("https://x.googlevideo.com/videoplayback?a=1&c=ANDROID_VR&b=2"));
        assertEquals(Optional.of(YoutubePlayerClient.ANDROID), YoutubePlayerClient
                .ofStreamingUrl("https://x.googlevideo.com/videoplayback?a=1&c=ANDROID&b=2"));
    }

    @Test
    void streamingUrlOfAnotherClientIsNotRecognized() {
        assertEquals(Optional.empty(), YoutubePlayerClient.ofStreamingUrl(
                "https://x.googlevideo.com/videoplayback?a=1&c=WEB&b=2"));
        assertEquals(Optional.empty(), YoutubePlayerClient.ofStreamingUrl(
                "https://x.googlevideo.com/videoplayback?a=1&abc=IOS"));
        assertEquals(Optional.empty(), YoutubePlayerClient.ofStreamingUrl(
                "https://x.googlevideo.com/videoplayback?a=1"));
    }

    @Test
    void onlyAndroidVrDropsItsMuxedFormats() {
        assertFalse(YoutubePlayerClient.ANDROID_VR.areMuxedFormatsUsable());
        assertTrue(YoutubePlayerClient.VISIONOS.areMuxedFormatsUsable());
        assertTrue(YoutubePlayerClient.IOS.areMuxedFormatsUsable());
        assertTrue(YoutubePlayerClient.ANDROID.areMuxedFormatsUsable());
    }

    @Test
    void visionOsIsTriedFirst() {
        assertEquals(YoutubePlayerClient.VISIONOS, YoutubePlayerClient.DEFAULT_CHAIN.get(0));
    }

    @Test
    void accountClientsAreRecognizedFromTheirStreamingUrls() {
        assertEquals(Optional.of(YoutubePlayerClient.WEB_EMBEDDED), YoutubePlayerClient
                .ofStreamingUrl("https://x.googlevideo.com/videoplayback?a=1&c=WEB_EMBEDDED_PLAYER"
                        + "&b=2"));
        assertEquals(Optional.of(YoutubePlayerClient.TV_DOWNGRADED), YoutubePlayerClient
                .ofStreamingUrl("https://x.googlevideo.com/videoplayback?a=1&c=TVHTML5"));
    }

    @Test
    void onlyTheAccountClientsNeedAnAccountAndTheJavaScriptPlayer() {
        for (final YoutubePlayerClient client : YoutubePlayerClient.values()) {
            final boolean account = client == YoutubePlayerClient.WEB_EMBEDDED
                    || client == YoutubePlayerClient.TV_DOWNGRADED;
            assertEquals(account, client.requiresAccount(), client.name());
            assertEquals(account, client.requiresJavaScript(), client.name());
        }
    }

    @Test
    void onlyTheEmbeddedPlayerUsesTheUserAgentOfTheBrowser() {
        for (final YoutubePlayerClient client : YoutubePlayerClient.values()) {
            assertEquals(client == YoutubePlayerClient.WEB_EMBEDDED, client.usesBrowserUserAgent(),
                    client.name());
        }
        assertEquals("Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
                YoutubePlayerClient.TV_DOWNGRADED.getUserAgent(null));
    }
}
