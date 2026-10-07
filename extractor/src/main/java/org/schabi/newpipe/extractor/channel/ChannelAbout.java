package org.schabi.newpipe.extractor.channel;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.List;

/**
 * What the "About" of a channel tells, which is more than what the page of the channel has: the
 * counts are exact and there is when the channel was created, where it is from and what it links
 * to.
 *
 * <p>
 * The values which the service did not give are {@code null}, or {@link #UNKNOWN_COUNT} for the
 * counts.
 * </p>
 *
 * @param description     the description of the channel, with the line breaks which it has
 * @param country         the country of the channel, in the language of the extractor
 * @param joinedDateText  the text which says when the channel was created, as the service words
 *                        it in the language of the extractor, for instance "Joined Feb 19, 2012"
 * @param joinedDate      the day when the channel was created, which is not known for all of the
 *                        languages
 * @param subscriberCount the number of subscribers, rounded the way the service shows it
 * @param viewCount       the number of views of all of the videos
 * @param videoCount      the exact number of videos
 * @param links           the links which the channel shows, such as its other websites
 */
public record ChannelAbout(@Nullable String description,
                           @Nullable String country,
                           @Nullable String joinedDateText,
                           @Nullable LocalDate joinedDate,
                           long subscriberCount,
                           long viewCount,
                           long videoCount,
                           @Nonnull List<Link> links) implements Serializable {

    /** The value of a count which was not given. */
    public static final long UNKNOWN_COUNT = -1;

    /**
     * A link of a channel.
     *
     * @param title the text which the channel gives to the link, such as "My shop"
     * @param url   the address, which is the address itself and not the one of a redirection of
     *              the service
     */
    public record Link(@Nonnull String title, @Nonnull String url) implements Serializable {
    }
}
