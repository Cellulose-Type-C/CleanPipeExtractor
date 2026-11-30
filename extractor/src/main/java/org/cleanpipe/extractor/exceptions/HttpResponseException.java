package org.cleanpipe.extractor.exceptions;

import org.cleanpipe.extractor.downloader.Response;

public class HttpResponseException extends ExtractionException {
    public HttpResponseException(final Response response) {
        this("Error in HTTP Response for " + response.latestUrl() + "\n\t"
            + response.responseCode() + " - " + response.responseMessage());
    }

    public HttpResponseException(final String message) {
        super(message);
    }
}
