package org.cleanpipe.extractor.feed;

import org.cleanpipe.extractor.ListExtractor;
import org.cleanpipe.extractor.StreamingService;
import org.cleanpipe.extractor.linkhandler.ListLinkHandler;
import org.cleanpipe.extractor.stream.StreamInfoItem;

/**
 * This class helps to extract items from lightweight feeds that the services may provide.
 * <p>
 * YouTube is an example of a service that has this alternative available.
 */
public abstract class FeedExtractor extends ListExtractor<StreamInfoItem> {
    public FeedExtractor(final StreamingService service, final ListLinkHandler listLinkHandler) {
        super(service, listLinkHandler);
    }
}
