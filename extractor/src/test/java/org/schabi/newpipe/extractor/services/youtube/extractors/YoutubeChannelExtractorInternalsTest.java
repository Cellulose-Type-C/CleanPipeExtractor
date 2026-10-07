package org.schabi.newpipe.extractor.services.youtube.extractors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;

import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.exceptions.ParsingException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

class YoutubeChannelExtractorInternalsTest {

    @Test
    void numbersOfVideosAreReadWhateverTheyAreWrittenLike() throws ParsingException {
        assertEquals(386, YoutubeChannelExtractor.parseVideoCount("386 videos"));
        assertEquals(1005, YoutubeChannelExtractor.parseVideoCount("1,005 videos"));
        assertEquals(1005, YoutubeChannelExtractor.parseVideoCount("1.005 videos"));
        assertEquals(1000, YoutubeChannelExtractor.parseVideoCount("1k videos"));
        assertEquals(1200, YoutubeChannelExtractor.parseVideoCount("1.2K videos"));
        assertEquals(2_500_000, YoutubeChannelExtractor.parseVideoCount("2.5M videos"));
        assertEquals(1, YoutubeChannelExtractor.parseVideoCount("1 video"));
        assertEquals(-1, YoutubeChannelExtractor.parseVideoCount("No videos"));
        assertEquals(-1, YoutubeChannelExtractor.parseVideoCount(null));
    }

    private static JsonObject selectedTab() throws Exception {
        try (InputStream in = YoutubeChannelExtractorInternalsTest.class
                .getResourceAsStream("/youtube/channel/videos_tab.json")) {
            return JsonParser.object().from(new String(in.readAllBytes(),
                            StandardCharsets.UTF_8))
                    .getObject("contents").getObject("twoColumnBrowseResultsRenderer")
                    .getArray("tabs").streamAsJsonObjects()
                    .map(tab -> tab.getObject("tabRenderer"))
                    .filter(tab -> tab.getBoolean("selected"))
                    .findFirst().orElseThrow();
        } catch (final IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void everyChipHasItsOwnToken() throws Exception {
        final JsonObject tab = selectedTab();

        final List<String> tokens = List.of(
                YoutubeChannelTabExtractor.findSortChipToken(tab, 0).orElseThrow(),
                YoutubeChannelTabExtractor.findSortChipToken(tab, 1).orElseThrow(),
                YoutubeChannelTabExtractor.findSortChipToken(tab, 2).orElseThrow());

        assertEquals(3, tokens.stream().distinct().count());
        assertTrue(YoutubeChannelTabExtractor.findSortChipToken(tab, 3).isEmpty());
        assertTrue(YoutubeChannelTabExtractor.findSortChipToken(tab, -1).isEmpty());
        assertTrue(YoutubeChannelTabExtractor.findSortChipToken(new JsonObject(), 1).isEmpty());
    }

    @Test
    void reloadedItemsAreTheOnesOfTheBodyAndNotTheOnesOfTheHeader() throws Exception {
        final JsonObject response;
        try (InputStream in = YoutubeChannelExtractorInternalsTest.class
                .getResourceAsStream("/youtube/channel/videos_popular.json")) {
            response = JsonParser.object().from(new String(in.readAllBytes(),
                    StandardCharsets.UTF_8));
        }

        final var items = YoutubeChannelTabExtractor.findReloadedItems(response).orElseThrow();

        assertTrue(items.getObject(0).has("richItemRenderer"), items.getObject(0).keySet()
                .toString());
        assertTrue(YoutubeChannelTabExtractor.findReloadedItems(new JsonObject()).isEmpty());
    }
}
