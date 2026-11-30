package org.cleanpipe.extractor.services;

import org.junit.jupiter.api.Test;

public interface BaseListExtractorTest extends BaseExtractorTest {
    @Test
    void testRelatedItems() throws Exception;
    @Test
    void testMoreRelatedItems() throws Exception;
}
