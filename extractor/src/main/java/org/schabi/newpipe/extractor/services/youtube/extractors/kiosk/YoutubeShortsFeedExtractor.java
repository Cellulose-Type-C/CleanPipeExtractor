package org.schabi.newpipe.extractor.services.youtube.extractors.kiosk;

import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.DISABLE_PRETTY_PRINT_PARAMETER;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.YOUTUBEI_V1_URL;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getJsonPostResponse;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getThumbnailsFromInfoItem;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.prepareDesktopJsonBuilder;
import static org.schabi.newpipe.extractor.utils.Utils.isNullOrEmpty;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonWriter;
import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.kiosk.KioskExtractor;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.localization.DateWrapper;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeChannelLinkHandlerFactory;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamInfoItemExtractor;
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector;
import org.schabi.newpipe.extractor.stream.StreamType;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The Shorts which YouTube plays to someone who has no history, one after the other without end.
 *
 * <p>
 * YouTube gives the sequence a few at a time: the first request gives a single Short and the
 * token to ask for the following ones, which are ten to fifteen. The first page is made of the
 * first requests, so that it is not almost empty, and the next page is the token of the last
 * one. The Shorts which come without their details, which is the case for about half of them, are
 * left out, as they would have no title.
 * </p>
 */
public class YoutubeShortsFeedExtractor extends KioskExtractor<StreamInfoItem> {

    /** The sequence which YouTube asks for when the Shorts tab is opened without a history. */
    private static final String SEQUENCE_PARAMETERS = "CA8=";
    private static final String ENDPOINT = "reel/reel_watch_sequence";
    /** The number of Shorts which the first page has, if YouTube gives that many. */
    private static final int FIRST_PAGE_SIZE = 10;
    private static final int MAX_FIRST_PAGE_REQUESTS = 4;

    @Nullable
    private JsonObject firstResponse;

    public YoutubeShortsFeedExtractor(final StreamingService streamingService,
                                      final ListLinkHandler linkHandler,
                                      final String kioskId) {
        super(streamingService, linkHandler, kioskId);
    }

    @Override
    public void onFetchPage(@Nonnull final Downloader downloader)
            throws IOException, ExtractionException {
        firstResponse = request(null);
    }

    @Nonnull
    private JsonObject request(@Nullable final String continuationToken)
            throws IOException, ExtractionException {
        final var builder = prepareDesktopJsonBuilder(
                getExtractorLocalization(), getExtractorContentCountry());
        if (continuationToken == null) {
            builder.value("sequenceParams", SEQUENCE_PARAMETERS);
        } else {
            builder.value("continuation", continuationToken);
        }
        return getJsonPostResponse(ENDPOINT,
                JsonWriter.string(builder.done()).getBytes(StandardCharsets.UTF_8),
                getExtractorLocalization());
    }

    @Nonnull
    @Override
    public String getName() {
        // The name of the list is what YouTube calls the tab
        return "Shorts";
    }

    @Nonnull
    @Override
    public InfoItemsPage<StreamInfoItem> getInitialPage() throws IOException, ExtractionException {
        if (firstResponse == null) {
            throw new ExtractionException("The page was not fetched");
        }

        final StreamInfoItemsCollector collector = new StreamInfoItemsCollector(getServiceId());
        final Set<String> seen = new HashSet<>();

        JsonObject response = firstResponse;
        String token = getContinuationToken(response);
        int committed = collect(response, collector, seen);
        for (int i = 1; i < MAX_FIRST_PAGE_REQUESTS
                && committed < FIRST_PAGE_SIZE && token != null; i++) {
            response = request(token);
            token = getContinuationToken(response);
            committed += collect(response, collector, seen);
        }

        if (committed == 0) {
            throw new ContentNotAvailableException("YouTube gave no Shorts");
        }

        return new InfoItemsPage<>(collector, getNextPage(token));
    }

    @Override
    public InfoItemsPage<StreamInfoItem> getPage(final Page page)
            throws IOException, ExtractionException {
        if (page == null || page.getBody() == null) {
            throw new IllegalArgumentException("Page is null or doesn't contain a body");
        }

        final JsonObject response = getJsonPostResponse(
                ENDPOINT, page.getBody(), getExtractorLocalization());
        final StreamInfoItemsCollector collector = new StreamInfoItemsCollector(getServiceId());
        collect(response, collector, new HashSet<>());
        return new InfoItemsPage<>(collector, getNextPage(getContinuationToken(response)));
    }

    @Nullable
    private Page getNextPage(@Nullable final String token)
            throws IOException, ExtractionException {
        if (token == null) {
            return null;
        }

        final byte[] body = JsonWriter.string(prepareDesktopJsonBuilder(
                        getExtractorLocalization(), getExtractorContentCountry())
                        .value("continuation", token)
                        .done())
                .getBytes(StandardCharsets.UTF_8);
        // The URL is not used, it is given for the page to be valid
        return new Page(YOUTUBEI_V1_URL + ENDPOINT + "?" + DISABLE_PRETTY_PRINT_PARAMETER,
                null, null, null, body);
    }

    @Nullable
    static String getContinuationToken(@Nonnull final JsonObject response) {
        final String token = response.getObject("continuationEndpoint")
                .getObject("continuationCommand").getString("token");
        return isNullOrEmpty(token) ? null : token;
    }

    private int collect(@Nonnull final JsonObject response,
                        @Nonnull final StreamInfoItemsCollector collector,
                        @Nonnull final Set<String> seen) {
        int committed = 0;
        for (final Object entry : response.getArray("entries")) {
            if (!(entry instanceof JsonObject)) {
                continue;
            }

            final JsonObject endpoint = ((JsonObject) entry).getObject("command")
                    .getObject("reelWatchEndpoint");
            final JsonObject player = endpoint.getObject("unserializedPrefetchData")
                    .getObject("playerResponse");
            final JsonObject details = player.getObject("videoDetails");
            final String videoId = details.getString("videoId", "");
            if (videoId.isEmpty() || isNullOrEmpty(details.getString("title"))
                    || !seen.add(videoId)) {
                continue;
            }

            collector.commit(new ShortInfoItemExtractor(details, player.getObject("microformat")
                    .getObject("playerMicroformatRenderer")));
            committed++;
        }
        return committed;
    }

    /** A Short as the sequence describes it. */
    static final class ShortInfoItemExtractor implements StreamInfoItemExtractor {

        @Nonnull
        private final JsonObject details;
        @Nonnull
        private final JsonObject microformat;

        ShortInfoItemExtractor(@Nonnull final JsonObject details,
                               @Nonnull final JsonObject microformat) {
            this.details = details;
            this.microformat = microformat;
        }

        @Override
        public String getName() {
            return details.getString("title");
        }

        @Override
        public String getUrl() throws ParsingException {
            return YoutubeStreamLinkHandlerFactory.getInstance().getUrl(
                    details.getString("videoId"));
        }

        @Nonnull
        @Override
        public List<Image> getThumbnails() throws ParsingException {
            return getThumbnailsFromInfoItem(details);
        }

        @Override
        public StreamType getStreamType() {
            return StreamType.VIDEO_STREAM;
        }

        @Override
        public boolean isAd() {
            return false;
        }

        @Override
        public long getDuration() {
            try {
                return Long.parseLong(details.getString("lengthSeconds", ""));
            } catch (final NumberFormatException e) {
                return -1;
            }
        }

        @Override
        public long getViewCount() {
            // The sequence does not tell it
            return -1;
        }

        @Override
        public String getUploaderName() {
            return details.getString("author");
        }

        @Override
        public String getUploaderUrl() throws ParsingException {
            final String channelId = details.getString("channelId");
            if (isNullOrEmpty(channelId)) {
                throw new ParsingException("Could not get the channel of the Short");
            }
            return YoutubeChannelLinkHandlerFactory.getInstance().getUrl("channel/" + channelId);
        }

        @Override
        public boolean isUploaderVerified() {
            return false;
        }

        @Nullable
        @Override
        public String getTextualUploadDate() {
            return microformat.getString("publishDate");
        }

        @Nullable
        @Override
        public DateWrapper getUploadDate() {
            final String date = microformat.getString("publishDate");
            if (isNullOrEmpty(date)) {
                return null;
            }
            try {
                return new DateWrapper(OffsetDateTime.parse(date));
            } catch (final DateTimeParseException e) {
                return null;
            }
        }

        @Override
        public boolean isShortFormContent() {
            return true;
        }
    }
}
