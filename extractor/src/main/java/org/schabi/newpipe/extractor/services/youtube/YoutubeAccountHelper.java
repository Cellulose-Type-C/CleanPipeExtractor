package org.schabi.newpipe.extractor.services.youtube;

import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getJsonPostResponse;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getTextFromObject;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.prepareDesktopJsonBuilder;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonWriter;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.NotSignedInException;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class YoutubeAccountHelper {

    private YoutubeAccountHelper() {
    }

    /**
     * Asks YouTube who is signed in, which also tells whether it accepts the session.
     *
     * @throws NotSignedInException if there is no account, or YouTube answers as if nobody was
     *                              signed in
     */
    @Nonnull
    static YoutubeAccountInfo getAccountInfo(@Nonnull final Localization localization,
                                             @Nonnull final ContentCountry contentCountry)
            throws IOException, ExtractionException {
        if (!YoutubeAuth.isSignedIn()) {
            throw new NotSignedInException("Nobody is signed in");
        }

        final byte[] body = JsonWriter.string(
                        prepareDesktopJsonBuilder(localization, contentCountry, true).done())
                .getBytes(StandardCharsets.UTF_8);
        final JsonObject response = getJsonPostResponse("account/account_menu", body,
                localization);

        return parseAccountInfo(response);
    }

    @Nonnull
    static YoutubeAccountInfo parseAccountInfo(@Nonnull final JsonObject response)
            throws NotSignedInException {
        if (response.getObject("responseContext").getObject("mainAppWebResponseContext")
                .getBoolean("loggedOut", false)) {
            throw new NotSignedInException("YouTube does not accept the session of the account");
        }

        // The layout of the menu is not a contract, so what is not found is just not shown
        final JsonArray actions = response.getArray("actions");
        for (int i = 0; i < actions.size(); i++) {
            final JsonObject header = actions.getObject(i).getObject("openPopupAction")
                    .getObject("popup").getObject("multiPageMenuRenderer").getObject("header")
                    .getObject("activeAccountHeaderRenderer");
            if (!header.isEmpty()) {
                return new YoutubeAccountInfo(
                        text(header.getObject("accountName")),
                        text(header.getObject("channelHandle")),
                        text(header.getObject("email")),
                        avatar(header.getObject("accountPhoto")));
            }
        }
        return new YoutubeAccountInfo(null, null, null, null);
    }

    @Nullable
    private static String text(@Nonnull final JsonObject textObject) {
        final String text = getTextFromObject(textObject);
        return text == null || text.isEmpty() ? null : text;
    }

    @Nullable
    private static String avatar(@Nonnull final JsonObject photo) {
        final JsonArray thumbnails = photo.getArray("thumbnails");
        // The last one is the biggest
        for (int i = thumbnails.size() - 1; i >= 0; i--) {
            final String url = thumbnails.getObject(i).getString("url");
            if (url != null && !url.isEmpty()) {
                return YoutubeParsingHelper.fixThumbnailUrl(url);
            }
        }
        return null;
    }
}
