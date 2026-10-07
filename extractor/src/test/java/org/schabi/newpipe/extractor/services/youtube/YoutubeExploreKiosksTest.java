package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.channel.ChannelInfoItem;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.kiosk.KioskExtractor;
import org.schabi.newpipe.extractor.kiosk.KioskList;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeBrowseChannelsExtractor;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The lists of the Explore page, with the shape of the pages of YouTube as they were in October
 * 2026 (the files of {@code youtube/explore} are real responses reduced to a few items).
 */
class YoutubeExploreKiosksTest {

    /** Answers with a file for the browse requests whose body has what is asked for. */
    private static final class Pages extends Downloader {
        final Map<String, String> byBodyPart = new HashMap<>();
        final java.util.List<String> bodies = new java.util.ArrayList<>();

        @Override
        public Response execute(final Request request) throws IOException {
            final String url = request.url();
            if (url.endsWith("/sw.js")) {
                return answer(200, "INNERTUBE_CONTEXT_CLIENT_VERSION\":\"2.20260101.00.00\"", url);
            }

            final byte[] data = request.dataToSend();
            final String body = data == null ? "" : new String(data, StandardCharsets.UTF_8);
            bodies.add(body);
            for (final Map.Entry<String, String> entry : byBodyPart.entrySet()) {
                if (body.contains(entry.getKey())) {
                    return answer(200, entry.getValue(), url);
                }
            }
            return answer(404, "{}", url);
        }

        private static Response answer(final int code, final String body, final String url) {
            return new Response(code, "", Map.of("Content-Type", List.of("application/json")),
                    body, url);
        }
    }

    private static String file(final String name) throws IOException {
        try (InputStream in = YoutubeExploreKiosksTest.class
                .getResourceAsStream("/youtube/explore/" + name)) {
            assertNotNull(in, name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private final Pages pages = new Pages();

    @BeforeEach
    void setUp() {
        NewPipe.init(pages);
        YoutubeParsingHelper.resetClientVersion();
    }

    @AfterEach
    void tearDown() {
        YoutubeParsingHelper.resetClientVersion();
    }

    private static KioskExtractor<?> kiosk(final String id) throws Exception {
        return ServiceList.YouTube.getKioskList().getExtractorById(id, null);
    }

    @SuppressWarnings("unchecked")
    private static InfoItemsPage<StreamInfoItem> firstPage(final String id) throws Exception {
        final KioskExtractor<StreamInfoItem> extractor =
                (KioskExtractor<StreamInfoItem>) kiosk(id);
        extractor.fetchPage();
        return extractor.getInitialPage();
    }

    // The list of lists

    @Test
    void hypeIsTheFirstListAndTheListOfAnotherTimeIsGone() throws Exception {
        final KioskList list = ServiceList.YouTube.getKioskList();

        assertEquals("hype", list.getDefaultKioskId());
        assertEquals(java.util.Set.of("hype", "live", "shorts", "topic_news", "topic_sports",
                        "topic_fashion_and_beauty", "trending_gaming", "trending_music",
                        "trending_movies_and_shows", "trending_podcasts_episodes"),
                list.getAvailableKiosks());
        // The list which YouTube removed answers with an error, so it is not offered
        assertFalse(list.getAvailableKiosks().contains("Trending"));
    }

    @Test
    void everyListIsFoundByItsAddress() throws Exception {
        final KioskList list = ServiceList.YouTube.getKioskList();

        for (final String id : list.getAvailableKiosks()) {
            final String url = list.getExtractorById(id, null).getUrl();
            assertEquals(id, list.getExtractorByUrl(url, null).getId(), url);
        }
    }

    // Hype

    @Test
    void hypeListsTheTopPlaylist() throws Exception {
        pages.byBodyPart.put("FEhype_leaderboard", file("hype_leaderboard.json"));
        pages.byBodyPart.put("\"VLOL", file("hype_top_playlist.json"));

        final KioskExtractor<?> extractor = kiosk("hype");
        extractor.fetchPage();
        final InfoItemsPage<?> page = extractor.getInitialPage();

        assertEquals("India's top hyped videos", extractor.getName());
        assertEquals(3, page.getItems().size());
        assertNull(page.getNextPage());
        final StreamInfoItem first = (StreamInfoItem) page.getItems().get(0);
        assertTrue(first.getUrl().startsWith("https://www.youtube.com/watch?v="), first.getUrl());
        assertFalse(first.getName().isEmpty());
        assertTrue(pages.bodies.stream().anyMatch(b -> b.contains("VLOLZS7aVd9DZH4mYsEv9_DrLSsNY7CCE6BIw")));
    }

    @Test
    void hypeFallsBackToTheVideosOfTheLeaderboardWhenThePlaylistIsNotThere() throws Exception {
        // The playlist answers with something which is not a page
        pages.byBodyPart.put("FEhype_leaderboard", file("hype_leaderboard.json"));

        final KioskExtractor<?> extractor = kiosk("hype");
        extractor.fetchPage();
        final InfoItemsPage<?> page = extractor.getInitialPage();

        assertEquals("Top 100", extractor.getName());
        assertEquals(3, page.getItems().size());
    }

    @Test
    void hypeWithoutVideosIsNotAvailable() throws Exception {
        pages.byBodyPart.put("FEhype_leaderboard",
                "{\"contents\":{\"twoColumnBrowseResultsRenderer\":{\"tabs\":[]}},"
                        + "\"padding\":\"" + "x".repeat(60) + "\"}");

        final KioskExtractor<?> extractor = kiosk("hype");
        extractor.fetchPage();

        assertThrows(ContentNotAvailableException.class, extractor::getInitialPage);
    }

    // Topics

    @Test
    void newsListsTheVideosOfTheSelectedTabOnce() throws Exception {
        pages.byBodyPart.put("UCYfdidRxbB8Qhf0Nx7ioOYw", file("topic_news.json"));

        final KioskExtractor<?> extractor = kiosk("topic_news");
        extractor.fetchPage();
        final InfoItemsPage<?> page = extractor.getInitialPage();

        assertEquals("News", extractor.getName());
        assertFalse(page.getItems().isEmpty());
        assertEquals(page.getItems().stream().map(i -> i.getUrl()).distinct().count(),
                page.getItems().size());
        assertNull(page.getNextPage());
        assertTrue(page.getItems().get(0) instanceof StreamInfoItem);
    }

    @Test
    void sportsHasItsNameInTheCarouselOfTheHeader() throws Exception {
        pages.byBodyPart.put("UCEgdi0XIXXZ-qJOFPf4JSKw", file("topic_sports.json"));

        final KioskExtractor<?> extractor = kiosk("topic_sports");
        extractor.fetchPage();

        assertEquals("Sports", extractor.getName());
        assertFalse(extractor.getInitialPage().getItems().isEmpty());
    }

    @Test
    void aTopicWhichYouTubeNoLongerHasIsNotAvailable() throws Exception {
        pages.byBodyPart.put("UCEgdi0XIXXZ-qJOFPf4JSKw",
                "{\"error\":{\"code\":404,\"message\":\"" + "x".repeat(60) + "\"}}");

        final KioskExtractor<?> extractor = kiosk("topic_sports");

        assertThrows(ExtractionException.class, extractor::fetchPage);
    }

    // Shorts

    @Test
    void shortsFirstPageIsMadeOfTheFirstRequestsAndLeavesOutTheOnesWithoutDetails()
            throws Exception {
        pages.byBodyPart.put("\"sequenceParams\"", file("shorts_first.json"));
        pages.byBodyPart.put("\"continuation\"", file("shorts_next.json"));

        final InfoItemsPage<StreamInfoItem> page = firstPage("shorts");

        // Four of the seven which the continuation has come without their title
        assertTrue(page.getItems().size() >= 3, "" + page.getItems().size());
        assertNotNull(page.getNextPage());
        for (final StreamInfoItem item : page.getItems()) {
            assertTrue(item.isShortFormContent());
            assertFalse(item.getName().isEmpty());
            assertTrue(item.getDuration() > 0);
            assertNotNull(item.getUploaderName());
            assertTrue(item.getUploaderUrl().startsWith("https://www.youtube.com/channel/UC"));
            assertNotNull(item.getUploadDate());
        }
    }

    @Test
    void shortsNextPageContinuesTheSequence() throws Exception {
        pages.byBodyPart.put("\"sequenceParams\"", file("shorts_first.json"));
        pages.byBodyPart.put("\"continuation\"", file("shorts_next.json"));

        final KioskExtractor<StreamInfoItem> extractor =
                (KioskExtractor<StreamInfoItem>) kiosk("shorts");
        extractor.fetchPage();
        final InfoItemsPage<StreamInfoItem> first = extractor.getInitialPage();
        final InfoItemsPage<StreamInfoItem> second = extractor.getPage(first.getNextPage());

        assertFalse(second.getItems().isEmpty());
        assertNotNull(second.getNextPage());
    }

    @Test
    void shortsWithNothingAreNotAvailable() throws Exception {
        pages.byBodyPart.put("\"sequenceParams\"",
                "{\"entries\":[],\"padding\":\"" + "x".repeat(60) + "\"}");

        final KioskExtractor<?> extractor = kiosk("shorts");
        extractor.fetchPage();

        assertThrows(ContentNotAvailableException.class, extractor::getInitialPage);
    }

    // Channels to browse

    @Test
    void channelsToBrowseAreByCategoryAndOnceEach() throws Exception {
        pages.byBodyPart.put("FEguide_builder", file("browse_channels.json"));

        final YoutubeBrowseChannelsExtractor extractor =
                ServiceList.YouTube.getBrowseChannelsExtractor();
        extractor.fetchPage();
        final List<YoutubeBrowseChannelsExtractor.Shelf> shelves = extractor.getShelves();

        assertEquals(List.of("Best of YouTube", "Beauty & Fashion", "Comedy"),
                shelves.stream().map(YoutubeBrowseChannelsExtractor.Shelf::title).toList());
        final ChannelInfoItem first = shelves.get(0).channels().get(0);
        assertEquals("Music", first.getName());
        assertEquals("https://www.youtube.com/channel/UC-9-kyTW8ZkZNDHQJ6FgpwQ", first.getUrl());
        assertEquals(128_000_000L, first.getSubscriberCount());
        assertFalse(first.getThumbnails().isEmpty());

        final InfoItemsPage<ChannelInfoItem> all = extractor.getInitialPage();
        assertEquals(shelves.stream().mapToInt(s -> s.channels().size()).sum(),
                all.getItems().size());
        assertNull(all.getNextPage());
    }
}
