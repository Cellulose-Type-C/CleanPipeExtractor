package org.schabi.newpipe.extractor.services.youtube.extractors.kiosk;

import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getJsonPostResponse;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getTextFromObject;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.prepareDesktopJsonBuilder;
import static org.schabi.newpipe.extractor.utils.Utils.isNullOrEmpty;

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
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * The videos of a topic of YouTube such as News, Sports, or Fashion and Beauty, which are the
 * pages of channels which YouTube makes and which have the videos which it recommends for the
 * topic, in the place of the viewer. They need no account.
 *
 * <p>
 * The page of the topic is the page of the channel, which has the shelves of the tab which is
 * selected, such as the top stories of News. The videos of the shelves are listed one after the
 * other, and they are all on the first page, as there is nothing else to load.
 * </p>
 */
public class YoutubeTopicExtractor extends KioskExtractor<StreamInfoItem> {

    private final String channelId;
    private JsonObject topicPage;

    /**
     * @param channelId the channel which YouTube makes for the topic
     */
    public YoutubeTopicExtractor(final StreamingService streamingService,
                                 final ListLinkHandler linkHandler,
                                 final String kioskId,
                                 final String channelId) {
        super(streamingService, linkHandler, kioskId);
        this.channelId = channelId;
    }

    @Override
    public void onFetchPage(@Nonnull final Downloader downloader)
            throws IOException, ExtractionException {
        final byte[] body = JsonWriter.string(prepareDesktopJsonBuilder(
                        getExtractorLocalization(), getExtractorContentCountry())
                        .value("browseId", channelId)
                        .done())
                .getBytes(StandardCharsets.UTF_8);
        topicPage = getJsonPostResponse("browse", body, getExtractorLocalization());

        if (!topicPage.getObject("error").isEmpty()) {
            throw new ContentNotAvailableException("This topic page is not available");
        }
    }

    @Nonnull
    @Override
    public String getName() throws ParsingException {
        // The header is a carousel, a page or a tabbed header depending on the topic
        final JsonObject header = topicPage.getObject("header");
        String name = null;
        if (header.has("pageHeaderRenderer")) {
            name = header.getObject("pageHeaderRenderer").getString("pageTitle");
        } else if (header.has("carouselHeaderRenderer")) {
            name = getTextFromObject(header.getObject("carouselHeaderRenderer")
                    .getArray("contents").streamAsJsonObjects()
                    .map(content -> content.getObject("topicChannelDetailsRenderer"))
                    .map(details -> details.getObject("title"))
                    .filter(title -> !title.isEmpty())
                    .findFirst()
                    .orElse(new JsonObject()));
        } else if (header.has("c4TabbedHeaderRenderer")) {
            name = header.getObject("c4TabbedHeaderRenderer").getString("title");
        }

        if (isNullOrEmpty(name)) {
            name = topicPage.getObject("metadata").getObject("channelMetadataRenderer")
                    .getString("title");
        }
        if (isNullOrEmpty(name)) {
            throw new ParsingException("Could not get the name of the topic");
        }
        return name;
    }

    @Nonnull
    @Override
    public InfoItemsPage<StreamInfoItem> getInitialPage() throws ParsingException {
        final StreamInfoItemsCollector collector = new StreamInfoItemsCollector(getServiceId());

        final int found = topicPage.getObject("contents")
                .getObject("twoColumnBrowseResultsRenderer")
                .getArray("tabs")
                .streamAsJsonObjects()
                .map(tab -> tab.getObject("tabRenderer"))
                .filter(tab -> tab.getBoolean("selected") && tab.has("content"))
                .findFirst()
                .map(tab -> YoutubeKioskVideos.collect(
                        tab.getObject("content"), collector, getTimeAgoParser()))
                .orElse(0);

        if (found == 0) {
            throw new ContentNotAvailableException("The topic has no videos");
        }

        return new InfoItemsPage<>(collector, null);
    }

    @Override
    public InfoItemsPage<StreamInfoItem> getPage(final Page page) {
        return InfoItemsPage.emptyPage();
    }
}
