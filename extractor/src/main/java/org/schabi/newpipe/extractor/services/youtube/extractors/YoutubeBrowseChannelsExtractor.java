package org.schabi.newpipe.extractor.services.youtube.extractors;

import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getJsonPostResponse;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getTextFromObject;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.prepareDesktopJsonBuilder;
import static org.schabi.newpipe.extractor.utils.Utils.isNullOrEmpty;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonWriter;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.channel.ChannelInfoItem;
import org.schabi.newpipe.extractor.channel.ChannelInfoItemsCollector;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The channels which YouTube suggests to browse, in categories such as Music, Gaming, Comedy and
 * Tech, which are what the page "Browse channels" of YouTube shows. They need no account.
 *
 * <p>
 * {@link #getShelves()} has them by category, and {@link #getInitialPage()} has all of them in
 * one list, each channel once, in the order of the categories. There is nothing more to load, so
 * there is no next page.
 * </p>
 */
public class YoutubeBrowseChannelsExtractor extends ListExtractor<ChannelInfoItem> {

    private static final String BROWSE_ID = "FEguide_builder";

    /**
     * The channels of a category.
     *
     * @param title    the name of the category in the language of the extractor
     * @param channels the channels of the category
     */
    public record Shelf(@Nonnull String title, @Nonnull List<ChannelInfoItem> channels) {
    }

    private JsonObject response;

    public YoutubeBrowseChannelsExtractor(final StreamingService service,
                                          final ListLinkHandler linkHandler) {
        super(service, linkHandler);
    }

    @Override
    public void onFetchPage(@Nonnull final Downloader downloader)
            throws IOException, ExtractionException {
        final byte[] body = JsonWriter.string(prepareDesktopJsonBuilder(
                        getExtractorLocalization(), getExtractorContentCountry())
                        .value("browseId", BROWSE_ID)
                        .done())
                .getBytes(StandardCharsets.UTF_8);
        response = getJsonPostResponse("browse", body, getExtractorLocalization());
    }

    @Nonnull
    @Override
    public String getName() throws ParsingException {
        return getLinkHandler().getId();
    }

    /**
     * @return the categories, in the order of the page, without the ones which have no channel
     * @throws ContentNotAvailableException if the page has no channel at all
     */
    @Nonnull
    public List<Shelf> getShelves() throws ParsingException {
        final List<Shelf> shelves = new ArrayList<>();
        final Set<String> seen = new HashSet<>();

        response.getObject("contents").getObject("twoColumnBrowseResultsRenderer")
                .getArray("tabs").streamAsJsonObjects()
                .map(tab -> tab.getObject("tabRenderer").getObject("content")
                        .getObject("sectionListRenderer").getArray("contents"))
                .flatMap(JsonArray::streamAsJsonObjects)
                .flatMap(section -> section.getObject("itemSectionRenderer")
                        .getArray("contents").streamAsJsonObjects())
                .map(item -> item.getObject("shelfRenderer"))
                .forEachOrdered(shelf -> {
                    final ChannelInfoItemsCollector collector =
                            new ChannelInfoItemsCollector(getServiceId());
                    shelf.getObject("content").getObject("gridRenderer").getArray("items")
                            .streamAsJsonObjects()
                            .map(item -> item.getObject("gridChannelRenderer"))
                            .filter(channel -> !channel.isEmpty()
                                    && seen.add(channel.getString("channelId", "")))
                            .forEachOrdered(channel -> collector.commit(
                                    new YoutubeChannelInfoItemExtractor(channel)));

                    final String title = getTextFromObject(shelf.getObject("title"));
                    if (!collector.getItems().isEmpty() && !isNullOrEmpty(title)) {
                        shelves.add(new Shelf(title, collector.getItems()));
                    }
                });

        if (shelves.isEmpty()) {
            throw new ContentNotAvailableException("YouTube suggests no channel to browse");
        }
        return shelves;
    }

    @Nonnull
    @Override
    public InfoItemsPage<ChannelInfoItem> getInitialPage() throws ParsingException {
        final List<ChannelInfoItem> channels = new ArrayList<>();
        getShelves().forEach(shelf -> channels.addAll(shelf.channels()));
        return new InfoItemsPage<>(channels, null, List.of());
    }

    @Override
    public InfoItemsPage<ChannelInfoItem> getPage(final Page page) {
        return InfoItemsPage.emptyPage();
    }
}
