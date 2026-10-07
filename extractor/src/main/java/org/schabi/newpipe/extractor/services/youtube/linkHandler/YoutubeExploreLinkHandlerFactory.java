package org.schabi.newpipe.extractor.services.youtube.linkHandler;

import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.isInvidiousURL;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.isYoutubeURL;

import org.schabi.newpipe.extractor.linkhandler.ListLinkHandlerFactory;
import org.schabi.newpipe.extractor.utils.Utils;

import javax.annotation.Nonnull;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.List;

/**
 * The link handler of the lists of the Explore page which are not made from a feed of YouTube
 * which has a page of its own: each has an identifier and the address of the page of YouTube
 * which has what it lists.
 */
public final class YoutubeExploreLinkHandlerFactory extends ListLinkHandlerFactory {

    /** What YouTube calls "Hype": the videos from small channels which the viewers vote for. */
    public static final YoutubeExploreLinkHandlerFactory HYPE =
            new YoutubeExploreLinkHandlerFactory("hype", "/hype");

    /** What the Shorts tab of YouTube shows to someone who has no history. */
    public static final YoutubeExploreLinkHandlerFactory SHORTS =
            new YoutubeExploreLinkHandlerFactory("shorts", "/shorts");

    /** The page of the topic News, which is a channel which YouTube makes. */
    public static final YoutubeExploreLinkHandlerFactory NEWS =
            new YoutubeExploreLinkHandlerFactory("topic_news",
                    "/channel/UCYfdidRxbB8Qhf0Nx7ioOYw");

    /** The page of the topic Sports. */
    public static final YoutubeExploreLinkHandlerFactory SPORTS =
            new YoutubeExploreLinkHandlerFactory("topic_sports",
                    "/channel/UCEgdi0XIXXZ-qJOFPf4JSKw");

    /** The page of the topic Fashion and Beauty. */
    public static final YoutubeExploreLinkHandlerFactory FASHION_AND_BEAUTY =
            new YoutubeExploreLinkHandlerFactory("topic_fashion_and_beauty",
                    "/channel/UCrpQ4p1Ql_hG8rKXIKM1MOQ");

    /** What YouTube suggests to browse for channels, by category. */
    public static final YoutubeExploreLinkHandlerFactory CHANNELS =
            new YoutubeExploreLinkHandlerFactory("channels", "/feed/guide_builder");

    @Nonnull
    private final String kioskId;
    @Nonnull
    private final String path;

    private YoutubeExploreLinkHandlerFactory(@Nonnull final String kioskId,
                                             @Nonnull final String path) {
        this.kioskId = kioskId;
        this.path = path;
    }

    /** @return the identifier of the list */
    @Nonnull
    public String getKioskId() {
        return kioskId;
    }

    @Override
    public String getUrl(final String id,
                         final List<String> contentFilters,
                         final String sortFilter) {
        return "https://www.youtube.com" + path;
    }

    @Override
    public String getId(final String url) {
        return kioskId;
    }

    @Override
    public boolean onAcceptUrl(final String url) {
        final URL urlObj;
        try {
            urlObj = Utils.stringToURL(url);
        } catch (final MalformedURLException e) {
            return false;
        }

        return Utils.isHTTP(urlObj) && (isYoutubeURL(urlObj) || isInvidiousURL(urlObj))
                && path.equals(urlObj.getPath());
    }
}
