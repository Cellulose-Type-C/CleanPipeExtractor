package org.schabi.newpipe.extractor.services.youtube;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * Provides the account which the user signed in to YouTube with, to requests which are made to the
 * website of YouTube and YouTube Music: searches, channels, playlists, the player response used
 * for metadata, and so on. It is optional: without one, or while it has no cookies, everything is
 * requested anonymously.
 *
 * <p>
 * The extractor does not sign in, which has to be done by the user, for instance in a web view.
 * The application gives it the cookies which that produced, and the extractor sends them, with the
 * headers which prove that the request comes from the owner of the account, to the YouTube hosts
 * and to none other. They are never sent to the servers which streams are downloaded from, nor to
 * the requests of the mobile player clients, which do not take them.
 * </p>
 *
 * <p>
 * The cookies are credentials. Implementations should keep them encrypted and never log them, and
 * neither does the extractor.
 * </p>
 *
 * <p>
 * Methods are called from any thread, for each request, and should return quickly.
 * </p>
 *
 * @see YoutubeService#setAuthProvider(YoutubeAuthProvider)
 */
public interface YoutubeAuthProvider {

    /**
     * @return the cookies of the signed in account by name, which must at least contain
     * {@code SAPISID} or {@code __Secure-3PAPISID}, or {@code null} or empty if nobody is signed in
     */
    @Nullable
    Map<String, String> getCookies();

    /**
     * @return the index of the account among those which are signed in to the same browser
     * session, which is {@code 0} for the first one
     */
    default int getAuthUser() {
        return 0;
    }

    /**
     * Brand accounts, which are channels with their own name and subscriptions that a Google
     * account can act as, are selected with the identifier of the page.
     *
     * @return the identifier of the brand account to act as, or {@code null} for the Google
     * account itself
     */
    @Nullable
    default String getOnBehalfOfUser() {
        return null;
    }

    /**
     * Called when YouTube answers a request which carried the account as if nobody was signed in,
     * which is how it refuses a session which expired or was ended. The application can then ask
     * the user to sign in again. It is not called more than once in a while, and the request
     * which triggered it goes on anonymously.
     */
    default void onSessionRejected() {
    }
}
