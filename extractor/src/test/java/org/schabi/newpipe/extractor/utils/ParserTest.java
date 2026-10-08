package org.schabi.newpipe.extractor.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.regex.PatternSyntaxException;

class ParserTest {

    @Test
    void patternGivenAsTextIsCompiledOnce() {
        assertSame(Parser.compile("(\\d+) views"), Parser.compile("(\\d+) views"));
    }

    @Test
    void cachedPatternsMatchLikeFreshOnes() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertEquals("1234", Parser.matchGroup1("(\\d+) views", "1234 views"));
            assertEquals("K", Parser.matchGroup("[\\d]+([\\.,][\\d]+)?([KMBkmb])+", "1.5K", 2));
            assertTrue(Parser.isMatch("views$", "1234 views"));
            assertFalse(Parser.isMatch("views$", "1234 views ago"));
        }
    }

    @Test
    void manyDifferentPatternsStillWorkAfterTheCacheIsFull() throws Exception {
        // More than the cache keeps, as the patterns of searches and of URLs can differ every time
        for (int i = 0; i < 1000; i++) {
            assertEquals(String.valueOf(i), Parser.matchGroup1("id" + i + "=(\\d+)", "id" + i + "="
                    + i));
        }
        assertEquals("5", Parser.matchGroup1("id5=(\\d+)", "id5=5"));
    }

    @Test
    void invalidPatternFailsEveryTimeAndIsNotRemembered() {
        assertThrows(PatternSyntaxException.class, () -> Parser.compile("(unclosed"));
        assertThrows(PatternSyntaxException.class, () -> Parser.compile("(unclosed"));
    }
}
