package org.schabi.newpipe.extractor.services.youtube.extractors.kiosk;

import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getJsonPostResponse;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getTextFromObject;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.prepareDesktopJsonBuilder;
import static org.schabi.newpipe.extractor.utils.Utils.isNullOrEmpty;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonWriter;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.kiosk.KioskExtractor;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * The most hyped videos of the day, which replaces the Trending list that YouTube removed in July
 * 2025 as the list which is shown first.
 *
 * <p>
 * Hype is the leaderboard of the videos of the channels with less than 500 thousand subscribers
 * which the viewers vote for. It needs no account, and it has a list of its own of 100 videos in
 * the place of the viewer, the "Top 100", which is a playlist. If that playlist can't be got the
 * videos which the leaderboard itself shows for it are listed instead, which are fewer.
 * </p>
 */
public class YoutubeHypeExtractor extends KioskExtractor<StreamInfoItem> {

    private static final String LEADERBOARD_ID = "FEhype_leaderboard";
    private static final String BROWSE_ID = "browseId";

    @Nullable
    private JsonObject leaderboard;
    @Nullable
    private JsonObject topPlaylist;

    public YoutubeHypeExtractor(final StreamingService streamingService,
                                final ListLinkHandler linkHandler,
                                final String kioskId) {
        super(streamingService, linkHandler, kioskId);
    }

    @Override
    public void onFetchPage(@Nonnull final Downloader downloader)
            throws IOException, ExtractionException {
        leaderboard = browse(LEADERBOARD_ID);

        final String playlistBrowseId = findTopPlaylistBrowseId(findTopShelf(leaderboard));
        if (playlistBrowseId == null) {
            topPlaylist = null;
            return;
        }

        try {
            topPlaylist = browse(playlistBrowseId);
        } catch (final ParsingException e) {
            // The leaderboard still has the first videos of the list
            topPlaylist = null;
        }
    }

    @Nonnull
    private JsonObject browse(@Nonnull final String browseId)
            throws IOException, ExtractionException {
        final byte[] body = JsonWriter.string(prepareDesktopJsonBuilder(
                        getExtractorLocalization(), getExtractorContentCountry())
                        .value(BROWSE_ID, browseId)
                        .done())
                .getBytes(StandardCharsets.UTF_8);
        return getJsonPostResponse("browse", body, getExtractorLocalization());
    }

    /** @return the shelf of the best videos, which is the first one which lists videos */
    @Nullable
    static JsonObject findTopShelf(@Nonnull final JsonObject leaderboard) {
        return leaderboard.getObject("contents")
                .getObject("twoColumnBrowseResultsRenderer")
                .getArray("tabs")
                .streamAsJsonObjects()
                .map(tab -> tab.getObject("tabRenderer").getObject("content")
                        .getObject("sectionListRenderer").getArray("contents"))
                .flatMap(JsonArray::streamAsJsonObjects)
                .flatMap(section -> section.getObject("itemSectionRenderer")
                        .getArray("contents").streamAsJsonObjects())
                .map(item -> item.getObject("shelfRenderer"))
                .filter(shelf -> shelf.has("content"))
                .findFirst()
                .orElse(null);
    }

    /**
     * @return the browse id of the playlist which the "View all" button of the shelf opens, or
     * {@code null} if there is none
     */
    @Nullable
    static String findTopPlaylistBrowseId(@Nullable final JsonObject shelf) {
        if (shelf == null) {
            return null;
        }

        return shelf.getObject("menu").getObject("menuRenderer")
                .getArray("topLevelButtons")
                .streamAsJsonObjects()
                .map(button -> button.getObject("buttonRenderer")
                        .getObject("navigationEndpoint").getObject("browseEndpoint")
                        .getString(BROWSE_ID, ""))
                .filter(id -> id.startsWith("VL"))
                .findFirst()
                .orElse(null);
    }

    @Nonnull
    @Override
    public String getName() throws ParsingException {
        if (topPlaylist != null) {
            final String name = getTextFromObject(topPlaylist.getObject("header")
                    .getObject("playlistHeaderRenderer").getObject("title"));
            if (!isNullOrEmpty(name)) {
                return name;
            }
        }

        if (leaderboard != null) {
            final JsonObject shelf = findTopShelf(leaderboard);
            final String name = shelf == null ? null : getTextFromObject(shelf.getObject("title"));
            if (!isNullOrEmpty(name)) {
                return name;
            }
        }

        throw new ParsingException("Could not get the name of the Hype leaderboard");
    }

    @Nonnull
    @Override
    public InfoItemsPage<StreamInfoItem> getInitialPage() throws ParsingException {
        final StreamInfoItemsCollector collector = new StreamInfoItemsCollector(getServiceId());

        final int found;
        if (topPlaylist != null) {
            found = YoutubeKioskVideos.collect(
                    topPlaylist.getObject("contents"), collector, getTimeAgoParser());
        } else {
            final JsonObject shelf = leaderboard == null ? null : findTopShelf(leaderboard);
            found = shelf == null ? 0 : YoutubeKioskVideos.collect(
                    shelf.getObject("content"), collector, getTimeAgoParser());
        }

        if (found == 0) {
            // Hype is not offered everywhere, and then the leaderboard has no videos
            throw new ContentNotAvailableException("The Hype leaderboard has no videos");
        }

        return new InfoItemsPage<>(collector, null);
    }

    @Override
    public InfoItemsPage<StreamInfoItem> getPage(final Page page) {
        return InfoItemsPage.emptyPage();
    }
}
