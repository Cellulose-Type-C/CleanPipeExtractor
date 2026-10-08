package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.kiosk.KioskInfo;
import org.schabi.newpipe.extractor.playlist.PlaylistInfo;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.stream.StreamInfo;

/**
 * The few checks which tell that YouTube extraction works at all, one for each kind of page: a
 * video, a live list, a playlist, a channel and a search. They need the network, so they only run
 * with {@code -Djunit.tags=smoke} and the real downloader, which the scheduled workflow does.
 */
@Tag("smoke")
class YoutubeSmokeTest implements InitYoutubeTest {

    @BeforeAll
    @Override
    public void setUp() throws Exception {
        assumeTrue("REAL".equalsIgnoreCase(System.getProperty("downloader", "REAL")),
                "The smoke tests need the real downloader");
        InitYoutubeTest.super.setUp();
    }

    @Test
    void videoHasStreams() throws Exception {
        final StreamInfo info = StreamInfo.getInfo("https://www.youtube.com/watch?v=dQw4w9WgXcQ");

        assertFalse(info.getName().isEmpty());
        assertFalse(info.getAudioStreams().isEmpty());
        assertFalse(info.getVideoStreams().isEmpty() && info.getVideoOnlyStreams().isEmpty());
    }

    @Test
    void liveListHasVideos() throws Exception {
        final String url = ServiceList.YouTube.getKioskList()
                .getListLinkHandlerFactoryByType("live").fromId("live").getUrl();
        final KioskInfo info = KioskInfo.getInfo(ServiceList.YouTube, url);

        assertFalse(info.getRelatedItems().isEmpty());
    }

    @Test
    void playlistHasVideos() throws Exception {
        final PlaylistInfo info = PlaylistInfo.getInfo(
                "https://www.youtube.com/playlist?list=PL8dPuuaLjXtOAKed_MxxWBNaPno5h3Zs8");

        assertFalse(info.getName().isEmpty());
        assertFalse(info.getRelatedItems().isEmpty());
    }

    @Test
    void channelHasAName() throws Exception {
        final ChannelInfo info = ChannelInfo.getInfo(
                "https://www.youtube.com/channel/UCsXVk37bltHxD1rDPwtNM8Q");

        assertEquals("UCsXVk37bltHxD1rDPwtNM8Q", info.getId());
        assertFalse(info.getName().isEmpty());
    }

    @Test
    void searchFindsVideos() throws Exception {
        final SearchInfo info = SearchInfo.getInfo(ServiceList.YouTube,
                ServiceList.YouTube.getSearchQHFactory().fromQuery("rick astley"));

        assertFalse(info.getRelatedItems().isEmpty());
    }
}
