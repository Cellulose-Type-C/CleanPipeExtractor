package org.cleanpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.cleanpipe.extractor.ServiceList.YouTube;
import static org.cleanpipe.extractor.services.DefaultTests.assertNoMoreItems;
import static org.cleanpipe.extractor.services.DefaultTests.defaultTestRelatedItems;

import org.junit.jupiter.api.Test;
import org.cleanpipe.extractor.exceptions.ContentNotAvailableException;
import org.cleanpipe.extractor.exceptions.ParsingException;
import org.cleanpipe.extractor.services.BaseListExtractorTest;
import org.cleanpipe.extractor.services.DefaultSimpleExtractorTest;
import org.cleanpipe.extractor.services.youtube.extractors.YoutubeFeedExtractor;

public class YoutubeFeedExtractorTest {

    public static class Kurzgesagt extends DefaultSimpleExtractorTest<YoutubeFeedExtractor>
        implements BaseListExtractorTest, InitYoutubeTest {

        @Override
        protected YoutubeFeedExtractor createExtractor() throws Exception {
            return (YoutubeFeedExtractor) YouTube
                .getFeedExtractor("https://www.youtube.com/user/Kurzgesagt");
        }

        @Override
        @Test
        public void testServiceId() {
            assertEquals(YouTube.getServiceId(), extractor().getServiceId());
        }

        @Override
        @Test
        public void testName() {
            assertTrue(extractor().getName().startsWith("Kurzgesagt"));
        }

        @Override
        @Test
        public void testId() {
            assertEquals("UCsXVk37bltHxD1rDPwtNM8Q", extractor().getId());
        }

        @Override
        @Test
        public void testUrl() {
            assertEquals("https://www.youtube.com/channel/UCsXVk37bltHxD1rDPwtNM8Q", extractor().getUrl());
        }

        @Override
        @Test
        public void testOriginalUrl() throws ParsingException {
            assertEquals("https://www.youtube.com/user/Kurzgesagt", extractor().getOriginalUrl());
        }

        @Override
        @Test
        public void testRelatedItems() throws Exception {
            defaultTestRelatedItems(extractor());
        }

        @Override
        @Test
        public void testMoreRelatedItems() throws Exception {
            assertNoMoreItems(extractor());
        }
    }

    public static class NotAvailable implements InitYoutubeTest {

        @Test
        void AccountTerminatedFetch() throws Exception {
            final YoutubeFeedExtractor extractor = (YoutubeFeedExtractor) YouTube
                    .getFeedExtractor("https://www.youtube.com/channel/UCTGjY2I-ZUGnwVoWAGRd7XQ");
            assertThrows(ContentNotAvailableException.class, extractor::fetchPage);
        }
    }
}