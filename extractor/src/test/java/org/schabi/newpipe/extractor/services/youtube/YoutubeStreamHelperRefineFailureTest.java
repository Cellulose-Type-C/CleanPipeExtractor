package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;

import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException;
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException;
import org.schabi.newpipe.extractor.localization.ContentCountry;

class YoutubeStreamHelperRefineFailureTest {

    private static final ContentCountry INDIA = new ContentCountry("IN");
    private static final ExtractionException GENERIC =
            new ContentNotAvailableException("Got error ERROR: \"This video is unavailable\"");

    private static JsonObject metadata(final String availableCountries) {
        try {
            return JsonParser.object().from("{\"microformat\":{\"playerMicroformatRenderer\":"
                    + "{\"availableCountries\":" + availableCountries + "}}}");
        } catch (final Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void genericFailureOfAVideoNotAvailableInTheCountryIsGeographic() {
        final ExtractionException refined = YoutubeStreamHelper.refineFailure(GENERIC,
                metadata("[\"US\",\"GB\"]"), INDIA);

        assertInstanceOf(GeographicRestrictionException.class, refined);
        assertSame(GENERIC, refined.getCause());
        assertEquals("This video is not available in the country IN of the content",
                refined.getMessage());
    }

    @Test
    void failureStaysWhenTheVideoIsAvailableInTheCountry() {
        assertSame(GENERIC, YoutubeStreamHelper.refineFailure(GENERIC,
                metadata("[\"US\",\"IN\"]"), INDIA));
    }

    @Test
    void countryCodesAreComparedIgnoringTheCase() {
        assertSame(GENERIC, YoutubeStreamHelper.refineFailure(GENERIC,
                metadata("[\"in\"]"), INDIA));
    }

    @Test
    void failureStaysWithoutTheListOfCountries() {
        assertSame(GENERIC, YoutubeStreamHelper.refineFailure(GENERIC, metadata("[]"), INDIA));
        assertSame(GENERIC, YoutubeStreamHelper.refineFailure(GENERIC, new JsonObject(), INDIA));
    }

    @Test
    void failureStaysWithoutMetadata() {
        assertSame(GENERIC, YoutubeStreamHelper.refineFailure(GENERIC, null, INDIA));
    }

    @Test
    void specificFailuresAreNeverReplaced() {
        final ExtractionException age = new AgeRestrictedContentException("age");
        final ExtractionException geographic = new GeographicRestrictionException("geo");

        assertSame(age, YoutubeStreamHelper.refineFailure(age, metadata("[\"US\"]"), INDIA));
        assertSame(geographic,
                YoutubeStreamHelper.refineFailure(geographic, metadata("[\"US\"]"), INDIA));
    }

    @Test
    void entriesWhichAreNotCountryCodesAreIgnored() {
        assertSame(GENERIC, YoutubeStreamHelper.refineFailure(GENERIC,
                metadata("[1,null,{}]"), INDIA));
    }
}
