package org.schabi.newpipe.extractor.services.youtube.extractors.kiosk;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import org.schabi.newpipe.extractor.localization.TimeAgoParser;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemExtractor;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemLockupExtractor;
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.HashSet;
import java.util.Set;

/**
 * Finds the videos in the pages of YouTube which are made of shelves, such as the topic pages and
 * the Hype leaderboard, where they are in different layouts depending on the page and on the day.
 */
final class YoutubeKioskVideos {

    private static final String LOCKUP_VIEW_MODEL = "lockupViewModel";
    private static final String VIDEO_LOCKUP = "LOCKUP_CONTENT_TYPE_VIDEO";

    private YoutubeKioskVideos() {
    }

    /**
     * Commits the videos found anywhere in a part of a page, in the order they are in, once each.
     *
     * @param root          the part of the page, a {@link JsonObject} or a {@link JsonArray}
     * @param collector     where the videos are committed
     * @param timeAgoParser the parser of the upload dates
     * @return the number of videos which were found
     */
    static int collect(@Nullable final Object root,
                       @Nonnull final StreamInfoItemsCollector collector,
                       @Nullable final TimeAgoParser timeAgoParser) {
        final Set<String> seen = new HashSet<>();
        walk(root, collector, timeAgoParser, seen);
        return seen.size();
    }

    private static void walk(@Nullable final Object node,
                             @Nonnull final StreamInfoItemsCollector collector,
                             @Nullable final TimeAgoParser timeAgoParser,
                             @Nonnull final Set<String> seen) {
        if (node instanceof JsonArray) {
            for (final Object child : (JsonArray) node) {
                walk(child, collector, timeAgoParser, seen);
            }
        } else if (node instanceof JsonObject) {
            final JsonObject object = (JsonObject) node;
            for (final String key : object.keySet()) {
                final Object value = object.get(key);
                if (!(value instanceof JsonObject)) {
                    walk(value, collector, timeAgoParser, seen);
                    continue;
                }

                final JsonObject child = (JsonObject) value;
                switch (key) {
                    case "videoRenderer":
                    case "gridVideoRenderer":
                        if (seen.add(child.getString("videoId", ""))) {
                            collector.commit(
                                    new YoutubeStreamInfoItemExtractor(child, timeAgoParser));
                        }
                        break;
                    case LOCKUP_VIEW_MODEL:
                        if (VIDEO_LOCKUP.equals(child.getString("contentType"))) {
                            if (seen.add(child.getString("contentId", ""))) {
                                collector.commit(new YoutubeStreamInfoItemLockupExtractor(
                                        child, timeAgoParser));
                            }
                        }
                        // A lockup of another kind, such as a station or a playlist, is not a
                        // video and has no video inside
                        break;
                    default:
                        walk(child, collector, timeAgoParser, seen);
                        break;
                }
            }
        }
    }
}
