package org.schabi.newpipe.extractor.services.youtube.extractors;

import static org.schabi.newpipe.extractor.services.youtube.YoutubeChannelHelper.getChannelResponse;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.services.youtube.YoutubeChannelHelper;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeChannelTabLinkHandlerFactory;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * The search in a channel, which is what the search button of a channel page does on YouTube: the
 * videos, playlists and shows of the channel which match a text. It lists them like the tabs of
 * the channel do.
 *
 * <p>
 * It is made like a tab of the channel, from a link handler of the tab
 * {@link YoutubeChannelTabLinkHandlerFactory#SEARCH_TAB} whose sort filter is the text to search
 * for, so that the pages after the first one can be got with the service as it is done for the
 * tabs: {@code YouTube.getChannelTabLHFactory().fromQuery(channelId,
 * List.of(YoutubeChannelTabLinkHandlerFactory.SEARCH_TAB), query)}.
 * </p>
 */
public class YoutubeChannelSearchExtractor extends YoutubeChannelTabExtractor {

    /** The parameters of the tab "Search" of a channel. */
    private static final String SEARCH_TAB_PARAMETERS = "EgZzZWFyY2jyBgQKAloA";

    @Nonnull
    private final String query;

    public YoutubeChannelSearchExtractor(final StreamingService service,
                                         final ListLinkHandler linkHandler) {
        super(service, linkHandler);
        final String sortFilter = linkHandler.getSortFilter();
        this.query = sortFilter == null ? "" : sortFilter.trim();
    }

    @Nonnull
    @Override
    protected YoutubeChannelHelper.ChannelResponseData requestChannelResponse(
            @Nonnull final String resolvedChannelId) throws IOException, ExtractionException {
        if (query.isEmpty()) {
            throw new ParsingException("There is no text to search for in the channel");
        }

        return getChannelResponse(resolvedChannelId, SEARCH_TAB_PARAMETERS, query,
                getExtractorLocalization(), getExtractorContentCountry());
    }

    @Nullable
    @Override
    protected JsonArray fetchSortedItems() {
        // The sort filter of the search is its text, and the results have no other order
        return null;
    }

    @Nonnull
    @Override
    public String getUrl() throws ParsingException {
        return YoutubeChannelTabLinkHandlerFactory.getInstance().getUrl(
                "channel/" + getId(), List.of(YoutubeChannelTabLinkHandlerFactory.SEARCH_TAB),
                query);
    }

    @Override
    Optional<JsonObject> getTabData() {
        // The selected tab is the one of the search, which YouTube describes in a tab which
        // expands when it is the one which is selected
        return getResponseTabs()
                .filter(tab -> tab.getBoolean("selected") && tab.has("content"))
                .findFirst()
                .filter(YoutubeChannelTabExtractor::hasContent);
    }
}
