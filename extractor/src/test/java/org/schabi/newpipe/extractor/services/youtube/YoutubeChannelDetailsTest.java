package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.channel.ChannelAbout;
import org.schabi.newpipe.extractor.channel.ChannelExtractor;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeChannelTabLinkHandlerFactory;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the channel page offers beyond the basics: the handle, the number of videos, the About, the
 * order of the tabs and the search in the channel. The files of {@code youtube/channel} are real
 * responses of YouTube from October 2026, reduced to a few items.
 */
class YoutubeChannelDetailsTest {

    private static final String CHANNEL_ID = "UCX6OQ3DkcsbYNE6H8uQQuVA";
    private static final String VIDEOS_TAB_PARAMETERS = "EgZ2aWRlb3PyBgQKAjoA";
    private static final String SEARCH_TAB_PARAMETERS = "EgZzZWFyY2jyBgQKAloA";

    /** Answers with a file for the requests whose body has what is asked for, in this order. */
    private static final class Pages extends Downloader {
        final Map<String, String> byBodyPart = new LinkedHashMap<>();
        final List<String> bodies = new ArrayList<>();

        @Override
        public Response execute(final Request request) {
            final String url = request.url();
            if (url.endsWith("/sw.js")) {
                return answer("INNERTUBE_CONTEXT_CLIENT_VERSION\":\"2.20260101.00.00\"", url);
            }

            final byte[] data = request.dataToSend();
            final String body = data == null ? "" : new String(data, StandardCharsets.UTF_8);
            bodies.add(body);
            for (final Map.Entry<String, String> entry : byBodyPart.entrySet()) {
                if (body.contains(entry.getKey())) {
                    return answer(entry.getValue(), url);
                }
            }
            return new Response(404, "", Map.of(), "{}", url);
        }

        private static Response answer(final String body, final String url) {
            return new Response(200, "", Map.of("Content-Type", List.of("application/json")),
                    body, url);
        }
    }

    private static String file(final String name) throws IOException {
        try (InputStream in = YoutubeChannelDetailsTest.class
                .getResourceAsStream("/youtube/channel/" + name)) {
            assertNotNull(in, name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static JsonObject json(final String name) throws Exception {
        return JsonParser.object().from(file(name));
    }

    private static final String NO_RESULTS = "{\"contents\":{\"twoColumnBrowseResultsRenderer\":"
            + "{\"tabs\":[{\"expandableTabRenderer\":{\"selected\":true,\"content\":"
            + "{\"sectionListRenderer\":{\"contents\":[{\"itemSectionRenderer\":{\"contents\":"
            + "[{\"messageRenderer\":{\"text\":{\"simpleText\":\"No results found\"}}}]}}]}}}}]}}}";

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

    private ChannelExtractor channel() throws Exception {
        pages.byBodyPart.put(VIDEOS_TAB_PARAMETERS, file("videos_tab.json"));
        final ChannelExtractor extractor = ServiceList.YouTube.getChannelExtractor(
                "https://www.youtube.com/channel/" + CHANNEL_ID);
        extractor.fetchPage();
        return extractor;
    }

    // The handle and the number of videos

    @Test
    void channelHasItsHandleAndItsNumberOfVideos() throws Exception {
        final ChannelInfo info = ChannelInfo.getInfo(channel());

        assertEquals("@MrBeast", info.getHandle());
        // The page rounds it to "1k videos", the About has the exact one
        assertEquals(1000, info.getVideoCount());
        assertEquals(520_000_000, info.getSubscriberCount());
        assertTrue(info.getErrors().isEmpty(), info.getErrors().toString());
    }

    // The About

    @Test
    void aboutHasTheDetailsOfTheChannel() throws Exception {
        final ChannelExtractor extractor = channel();
        final String token = YoutubeChannelAboutHelper
                .findAboutToken(json("videos_tab.json").getObject("header")).orElseThrow();
        pages.byBodyPart.put("\"continuation\":\"" + token + "\"", file("about.json"));

        final ChannelAbout about = extractor.getAbout();

        assertNotNull(about);
        assertTrue(about.description().startsWith("SUBSCRIBE FOR A COOKIE!"));
        assertEquals("United States", about.country());
        assertEquals("Joined Feb 19, 2012", about.joinedDateText());
        assertEquals(LocalDate.of(2012, 2, 19), about.joinedDate());
        assertEquals(520_000_000L, about.subscriberCount());
        assertEquals(141_886_619_308L, about.viewCount());
        assertEquals(1005, about.videoCount());
        assertEquals(2, about.links().size());
        // The address is the one of the website, not the one of the redirection of YouTube
        assertEquals("https://www.themostdangerousgames.com/", about.links().get(0).url());
        assertEquals("$1,000,000 Contest", about.links().get(0).title());
    }

    @Test
    void aboutIsAskedWithTheTokenOfTheHeader() throws Exception {
        final String token = YoutubeChannelAboutHelper
                .findAboutToken(json("videos_tab.json").getObject("header")).orElseThrow();

        assertFalse(token.isEmpty());
        assertTrue(token.startsWith("4qmF"), token);
    }

    @Test
    void channelWithoutAPanelHasNoAbout() throws Exception {
        assertTrue(YoutubeChannelAboutHelper.findAboutToken(new JsonObject()).isEmpty());
        assertThrows(ParsingException.class,
                () -> YoutubeChannelAboutHelper.parse(new JsonObject(), Locale.ENGLISH));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "en-US|Joined Feb 19, 2012|2012-02-19",
            "en-GB|Joined 20 Feb 2012|2012-02-20",
            "en-GB|Joined 5 Sept 2019|2019-09-05",
            "de-DE|Beigetreten am 19. Feb. 2012|2012-02-19",
            "de-DE|Beigetreten am 3. März 2015|2015-03-03",
            "fr-FR|Inscrit le 19 févr. 2012|2012-02-19",
            "es-ES|Se unió el 19 feb 2012|2012-02-19",
            "pt-BR|Ingressou em 19 de fev. de 2012|2012-02-19",
            "ja-JP|登録日: 2012/02/19|2012-02-19",
            "zh-CN|注册日期：2012年2月19日|2012-02-19",
            "ko-KR|가입일: 2012. 2. 19.|2012-02-19"})
    void joinedDateIsReadInTheLanguagesWhichWriteItReadably(final String tag, final String text,
                                                           final String expected) {
        assertEquals(LocalDate.parse(expected), YoutubeChannelAboutHelper.parseDate(
                text, Locale.forLanguageTag(tag)));
    }

    @Test
    void joinedDateWhichCanNotBeReadIsNotGuessed() {
        assertNull(YoutubeChannelAboutHelper.parseDate("Joined sometime", Locale.US));
        assertNull(YoutubeChannelAboutHelper.parseDate("Joined 31 Foo 2012", Locale.US));
        assertNull(YoutubeChannelAboutHelper.parseDate("Joined Feb 30, 2012", Locale.US));
        assertNull(YoutubeChannelAboutHelper.parseDate("", Locale.US));
    }

    // The order of the tabs

    private static ListLinkHandler tab(final String tab, final String sort) throws Exception {
        return YoutubeChannelTabLinkHandlerFactory.getInstance().fromQuery(
                "channel/" + CHANNEL_ID, List.of(tab), sort);
    }

    @Test
    void sortFiltersAreTheThreeOrdersOfYouTube() {
        assertEquals(List.of("latest", "popular", "oldest"), List.of(
                YoutubeChannelTabLinkHandlerFactory.getInstance().getAvailableSortFilter()));
    }

    @Test
    void sortedTabsHaveTheirOwnAddress() throws Exception {
        // A cache which is keyed by the address must not give the latest videos for the popular ones
        final String latest = tab("videos", "latest").getUrl();
        final String popular = tab("videos", "popular").getUrl();
        final String oldest = tab("videos", "oldest").getUrl();

        assertEquals("https://www.youtube.com/channel/" + CHANNEL_ID + "/videos", latest);
        assertEquals(latest + "?view=0&sort=p", popular);
        assertEquals(latest + "?view=0&sort=da", oldest);
        assertEquals(latest, tab("videos", "").getUrl());
        // The other tabs are not sorted, whatever the filter says
        assertEquals("https://www.youtube.com/channel/" + CHANNEL_ID + "/playlists",
                tab("playlists", "").getUrl());
    }

    @Test
    void popularVideosAreListedInTheOrderWhichYouTubeGives() throws Exception {
        final String page = file("videos_tab.json");
        // The token of the chip Popular, which is the second one
        final String token = JsonParser.object().from(page).getObject("contents")
                .getObject("twoColumnBrowseResultsRenderer").getArray("tabs")
                .streamAsJsonObjects().map(t -> t.getObject("tabRenderer"))
                .filter(t -> t.getBoolean("selected")).findFirst().orElseThrow()
                .getObject("content").getObject("richGridRenderer").getObject("header")
                .getObject("chipBarViewModel").getArray("chips").getObject(1)
                .getObject("chipViewModel").getObject("tapCommand").getObject("innertubeCommand")
                .getObject("continuationCommand").getString("token");
        pages.byBodyPart.put(VIDEOS_TAB_PARAMETERS, page);
        pages.byBodyPart.put("\"continuation\":\"" + token + "\"", file("videos_popular.json"));

        final ChannelTabInfo latest = ChannelTabInfo.getInfo(ServiceList.YouTube,
                tab("videos", "latest"));
        final ChannelTabInfo popular = ChannelTabInfo.getInfo(ServiceList.YouTube,
                tab("videos", "popular"));

        assertFalse(latest.getRelatedItems().isEmpty());
        assertFalse(popular.getRelatedItems().isEmpty());
        assertNotEquals(latest.getRelatedItems().get(0).getUrl(),
                popular.getRelatedItems().get(0).getUrl());
        assertTrue(popular.getRelatedItems().get(0) instanceof StreamInfoItem);
        // The sorted list goes on with the pages which YouTube gives for that order
        assertNotNull(popular.getNextPage());
    }

    @Test
    void tabWhichCannotBeSortedSaysSo() throws Exception {
        // A channel with only a few videos, or a tab of another kind, has no chips
        pages.byBodyPart.put(VIDEOS_TAB_PARAMETERS,
                file("videos_tab.json").replaceAll("\"chipBarViewModel\"", "\"noChips\""));

        assertThrows(ParsingException.class, () -> ChannelTabInfo.getInfo(ServiceList.YouTube,
                tab("videos", "popular")));
    }

    @Test
    void unknownSortIsRefused() throws Exception {
        pages.byBodyPart.put(VIDEOS_TAB_PARAMETERS, file("videos_tab.json"));

        assertThrows(ParsingException.class, () -> ChannelTabInfo.getInfo(ServiceList.YouTube,
                tab("videos", "shiny")));
    }

    // The search in the channel

    @Test
    void searchInTheChannelListsTheMatchingItems() throws Exception {
        pages.byBodyPart.put(SEARCH_TAB_PARAMETERS, file("search.json"));
        final ListLinkHandler handler = tab("search", "chocolate");

        final ChannelTabInfo info = ChannelTabInfo.getInfo(ServiceList.YouTube, handler);

        assertEquals("https://www.youtube.com/channel/" + CHANNEL_ID
                + "/search?query=chocolate", handler.getUrl());
        assertEquals("search", info.getName());
        assertFalse(info.getRelatedItems().isEmpty());
        assertTrue(info.getErrors().isEmpty(), info.getErrors().toString());
        assertTrue(pages.bodies.stream().anyMatch(b -> b.contains("\"query\":\"chocolate\"")));
        for (final InfoItem item : info.getRelatedItems()) {
            assertNotNull(item.getName(), item.getUrl());
        }
        assertNotNull(info.getNextPage());
    }

    @Test
    void searchWithoutTextIsRefused() throws Exception {
        assertThrows(ParsingException.class, () -> ChannelTabInfo.getInfo(ServiceList.YouTube,
                tab("search", "  ")));
    }

    @Test
    void searchWithoutResultsIsEmpty() throws Exception {
        pages.byBodyPart.put(SEARCH_TAB_PARAMETERS, NO_RESULTS);

        final ChannelTabInfo info = ChannelTabInfo.getInfo(ServiceList.YouTube,
                tab("search", "zzqxjkvv9921"));

        assertTrue(info.getRelatedItems().isEmpty());
        assertNull(info.getNextPage());
    }
}
