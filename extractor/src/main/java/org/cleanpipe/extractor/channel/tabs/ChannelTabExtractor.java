package org.cleanpipe.extractor.channel.tabs;

import org.cleanpipe.extractor.InfoItem;
import org.cleanpipe.extractor.ListExtractor;
import org.cleanpipe.extractor.StreamingService;
import org.cleanpipe.extractor.linkhandler.ListLinkHandler;

import javax.annotation.Nonnull;

/**
 * A {@link ListExtractor} of {@link InfoItem}s for tabs of channels.
 */
public abstract class ChannelTabExtractor extends ListExtractor<InfoItem> {

    protected ChannelTabExtractor(@Nonnull final StreamingService service,
                                  @Nonnull final ListLinkHandler linkHandler) {
        super(service, linkHandler);
    }

    @Nonnull
    @Override
    public String getName() {
        return getLinkHandler().getContentFilters().get(0);
    }
}
