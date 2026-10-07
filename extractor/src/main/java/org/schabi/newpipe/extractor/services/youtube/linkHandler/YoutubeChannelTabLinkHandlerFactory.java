package org.schabi.newpipe.extractor.services.youtube.linkHandler;

import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.exceptions.UnsupportedTabException;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandlerFactory;
import org.schabi.newpipe.extractor.utils.Utils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

public final class YoutubeChannelTabLinkHandlerFactory extends ListLinkHandlerFactory {
    private static final YoutubeChannelTabLinkHandlerFactory INSTANCE =
            new YoutubeChannelTabLinkHandlerFactory();

    /**
     * The tab which searches in the channel. It is not one of the tabs which a channel lists, and
     * it is made with {@code fromQuery(channelId, List.of(SEARCH_TAB), query)}: the text to search
     * for is given in the place of the sort filter, as a search has no order to choose.
     */
    public static final String SEARCH_TAB = "search";

    /** The order in which YouTube lists the most recent items first, which is the default. */
    public static final String SORT_LATEST = "latest";
    /** The order of the most viewed items first. */
    public static final String SORT_POPULAR = "popular";
    /** The order of the oldest items first. */
    public static final String SORT_OLDEST = "oldest";

    private YoutubeChannelTabLinkHandlerFactory() {
    }

    /**
     * The position of the chip which YouTube has for an order, among the chips of the tab, which
     * are always in the order Latest, Popular and Oldest, whatever the language is.
     *
     * @param sortFilter one of the available sort filters, or empty or {@code null} for the
     *                   default order
     * @return the position of the chip
     * @throws ParsingException if the sort filter is not one which is available
     */
    public static int getSortChipIndex(@Nullable final String sortFilter)
            throws ParsingException {
        if (sortFilter == null || sortFilter.isEmpty() || SORT_LATEST.equals(sortFilter)) {
            return 0;
        }
        switch (sortFilter) {
            case SORT_POPULAR:
                return 1;
            case SORT_OLDEST:
                return 2;
            default:
                throw new ParsingException("Unsupported sort filter of a channel tab: "
                        + sortFilter);
        }
    }

    public static YoutubeChannelTabLinkHandlerFactory getInstance() {
        return INSTANCE;
    }

    @Nonnull
    public static String getUrlSuffix(@Nonnull final String tab)
            throws UnsupportedTabException {
        switch (tab) {
            case ChannelTabs.VIDEOS:
                return "/videos";
            case ChannelTabs.SHORTS:
                return "/shorts";
            case ChannelTabs.LIVESTREAMS:
                return "/streams";
            case ChannelTabs.ALBUMS:
                return "/releases";
            case ChannelTabs.PLAYLISTS:
                return "/playlists";
            case ChannelTabs.COURSES:
                return "/courses";
            case ChannelTabs.PODCASTS:
                return "/podcasts";
            case SEARCH_TAB:
                return "/search";
            default:
                throw new UnsupportedTabException(tab);
        }
    }

    @Override
    public String getUrl(final String id,
                         final List<String> contentFilter,
                         final String sortFilter)
            throws ParsingException, UnsupportedOperationException {
        final String tab = contentFilter.get(0);
        final String url = "https://www.youtube.com/" + id + getUrlSuffix(tab);
        if (SEARCH_TAB.equals(tab) && sortFilter != null && !sortFilter.isEmpty()) {
            return url + "?query=" + Utils.encodeUrlUtf8(sortFilter);
        }

        // The address says the order as the page of YouTube does, so that the same list in
        // another order is not taken for the same address, for instance by a cache
        if (SORT_POPULAR.equals(sortFilter)) {
            return url + "?view=0&sort=p";
        } else if (SORT_OLDEST.equals(sortFilter)) {
            return url + "?view=0&sort=da";
        }
        return url;
    }

    @Override
    public String getId(final String url) throws ParsingException, UnsupportedOperationException {
        return YoutubeChannelLinkHandlerFactory.getInstance().getId(url);
    }

    @Override
    public boolean onAcceptUrl(final String url) throws ParsingException {
        try {
            getId(url);
        } catch (final ParsingException e) {
            return false;
        }
        return true;
    }

    @Override
    public String[] getAvailableSortFilter() {
        // Only the tabs of videos, Shorts and live streams can be sorted, and not even all of the
        // channels have the chips for it
        return new String[] {SORT_LATEST, SORT_POPULAR, SORT_OLDEST};
    }

    @Override
    public String[] getAvailableContentFilter() {
        return new String[] {
                ChannelTabs.VIDEOS,
                ChannelTabs.SHORTS,
                ChannelTabs.LIVESTREAMS,
                ChannelTabs.ALBUMS,
                ChannelTabs.COURSES,
                ChannelTabs.PODCASTS,
                ChannelTabs.PLAYLISTS,
        };
    }
}
