package org.schabi.newpipe.extractor.services.youtube;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Keeps what takes a long time to produce from a JavaScript player, which is the same for
 * everybody and for as long as YouTube serves that version of the player (some weeks), so that it
 * is only produced once and not each time the application starts.
 *
 * <p>
 * The extractor uses an in-memory store unless the application sets another one, which should
 * write to a file in a cache directory, as what is stored is a few megabytes of text per player
 * and can be produced again at any time. The text is safe to be kept, as it contains nothing but
 * the code of the player.
 * </p>
 *
 * <p>
 * Methods are called from any thread, but never at the same time for the same player.
 * </p>
 *
 * @see YoutubeService#setPreprocessedPlayerStore(YoutubePreprocessedPlayerStore)
 */
public interface YoutubePreprocessedPlayerStore {

    /**
     * @param playerId the identifier of the version of the player, which is safe to use in a file
     *                 name
     * @return what was saved for the player, or {@code null} if there is nothing, or it can not
     * be read
     */
    @Nullable
    String load(@Nonnull String playerId);

    /**
     * Keeps something for a player, replacing what was kept. Older players can be forgotten, as
     * YouTube serves one version at a time. A failure to keep it is not a failure of the
     * extraction, so it should not throw.
     *
     * @param playerId           the identifier of the version of the player
     * @param preprocessedPlayer what to keep
     */
    void save(@Nonnull String playerId, @Nonnull String preprocessedPlayer);
}
