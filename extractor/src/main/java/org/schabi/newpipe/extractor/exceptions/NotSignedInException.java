package org.schabi.newpipe.extractor.exceptions;

/**
 * Thrown when something needs the account of a signed in user and there is none, or the service
 * does not accept the one there is any more, for example because its session expired or was ended.
 */
public class NotSignedInException extends ExtractionException {
    public NotSignedInException(final String message) {
        super(message);
    }

    public NotSignedInException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
