package org.schabi.newpipe.extractor.services.youtube;

import javax.annotation.Nullable;

/**
 * What YouTube says about the account which is signed in, to show who is.
 *
 * @param name      the name of the account, or {@code null} if YouTube did not say it
 * @param handle    the {@code @handle} of its channel, or {@code null}
 * @param email     the email address of the Google account, or {@code null}. It is personal and
 *                  must not be logged.
 * @param avatarUrl the address of its picture, or {@code null}
 */
public record YoutubeAccountInfo(@Nullable String name,
                                 @Nullable String handle,
                                 @Nullable String email,
                                 @Nullable String avatarUrl) {
}
