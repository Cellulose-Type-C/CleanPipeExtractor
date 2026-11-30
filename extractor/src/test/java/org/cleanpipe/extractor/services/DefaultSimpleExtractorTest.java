package org.cleanpipe.extractor.services;

import org.cleanpipe.extractor.Extractor;

public abstract class DefaultSimpleExtractorTest<T extends Extractor> extends DefaultSimpleUntypedExtractorTest<T> {

    @Override
    protected void fetchExtractor(final T extractor) throws Exception {
        extractor.fetchPage();
    }
}
