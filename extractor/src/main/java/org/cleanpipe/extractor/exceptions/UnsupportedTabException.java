package org.cleanpipe.extractor.exceptions;

public final class UnsupportedTabException extends UnsupportedOperationException {
    public UnsupportedTabException(final String unsupportedTab) {
        super("Unsupported tab " + unsupportedTab);
    }
}
