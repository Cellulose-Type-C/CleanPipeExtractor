package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.grack.nanojson.JsonObject;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.exceptions.ParsingException;

/** Tests the reading of the initial data of a page, without network access. */
class YoutubeInitialDataTest {

    @Test
    void variableAssignment() throws Exception {
        final JsonObject data = YoutubeParsingHelper.getInitialData(
                "<script>var ytInitialData = {\"a\":{\"b\":1},\"c\":[1,2]};</script>");

        assertEquals(1, data.getObject("a").getInt("b"));
        assertEquals(2, data.getArray("c").size());
    }

    @Test
    void propertyOfWindow() throws Exception {
        final JsonObject data = YoutubeParsingHelper.getInitialData(
                "<script>window[\"ytInitialData\"] = {\"a\":\"b\"};\nwindow.other = 1;</script>");

        assertEquals("b", data.getString("a"));
    }

    @Test
    void whitespaceAroundTheAssignmentIsFree() throws Exception {
        final JsonObject data = YoutubeParsingHelper.getInitialData(
                "var ytInitialData\n =\n\t{\"a\":1};");

        assertEquals(1, data.getInt("a"));
    }

    @Test
    void endOfStatementInsideAStringDoesNotCutTheObject() throws Exception {
        final JsonObject data = YoutubeParsingHelper.getInitialData(
                "var ytInitialData = {\"text\":\"it ends with }; and {\",\"n\":2};var x = {};");

        assertEquals("it ends with }; and {", data.getString("text"));
        assertEquals(2, data.getInt("n"));
    }

    @Test
    void escapedQuoteInsideAStringIsNotTheEndOfTheString() throws Exception {
        final JsonObject data = YoutubeParsingHelper.getInitialData(
                "var ytInitialData = {\"text\":\"say \\\"}\\\" now\",\"n\":3};");

        assertEquals("say \"}\" now", data.getString("text"));
        assertEquals(3, data.getInt("n"));
    }

    @Test
    void mentionsWhichAreNotTheAssignmentAreSkipped() throws Exception {
        final JsonObject data = YoutubeParsingHelper.getInitialData(
                "// the ytInitialData of the page\nif (window.ytInitialData) {}\n"
                        + "var ytInitialData = {\"found\":true};");

        assertTrue(data.getBoolean("found"));
    }

    @Test
    void pageWithoutInitialDataIsAParsingException() {
        assertThrows(ParsingException.class,
                () -> YoutubeParsingHelper.getInitialData("<html>nothing</html>"));
        assertThrows(ParsingException.class,
                () -> YoutubeParsingHelper.getInitialData("var ytInitialData = null;"));
        // Not closed, as when the page was cut
        assertThrows(ParsingException.class,
                () -> YoutubeParsingHelper.getInitialData("var ytInitialData = {\"a\":{\"b\":1}"));
    }

    @Test
    void containsDigitLikeADuration() {
        assertTrue(YoutubeParsingHelper.containsDigit("12:34"));
        assertTrue(YoutubeParsingHelper.containsDigit("LIVE 3"));
        assertFalse(YoutubeParsingHelper.containsDigit("SHORTS"));
        assertFalse(YoutubeParsingHelper.containsDigit(""));
        // As with the pattern which this replaces, a line break makes it not match
        assertFalse(YoutubeParsingHelper.containsDigit("1\n2"));
    }
}
