package org.schabi.newpipe.extractor.services.youtube;

import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;

import javax.annotation.Nonnull;
import javax.net.ssl.SSLException;
import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

/**
 * Repeats a request which failed for a reason which is likely to be gone a moment later, such as
 * a connection which was reset, or a server which answered with an error, waiting longer after
 * each failure.
 *
 * <p>
 * Connections which are kept open and reused are closed by the other side from time to time, and
 * a request sent through one of them then fails, although a new connection would work. These are
 * the failures it is meant for. It does not repeat anything which waiting would not fix: no
 * network, a refused connection, a rate limit ({@code ReCaptchaException}), an answer which can't
 * be understood, or an interrupted thread.
 * </p>
 *
 * <p>
 * Only the {@link IOException}s are considered, so a request which is answered, whatever the
 * answer is, is never repeated, except if the answer is a server error and is turned into a
 * {@link TransientServerException} with {@link #checkServerError(Response)}.
 * </p>
 */
final class YoutubeRetry {

    /**
     * What to repeat.
     *
     * @param <T> the type of the result
     */
    @FunctionalInterface
    interface Attempt<T> {
        T run() throws IOException, ExtractionException;
    }

    /**
     * Waits, so that tests don't have to.
     */
    @FunctionalInterface
    interface Sleeper {
        void sleep(long milliseconds) throws InterruptedException;
    }

    /**
     * The answer of a server which could not handle the request, and which may when it is sent
     * again.
     */
    static final class TransientServerException extends IOException {
        TransientServerException(@Nonnull final String message) {
            super(message);
        }
    }

    /**
     * The first request is followed by up to two others, after about a quarter and a half of a
     * second. Waiting is done by the thread which makes the request, and what it takes is
     * what a user would otherwise see as a failure, so it is kept short.
     */
    static final YoutubeRetry DEFAULT = new YoutubeRetry(3, 250, Thread::sleep,
            () -> ThreadLocalRandom.current().nextDouble());

    private static final int MAX_CAUSE_DEPTH = 5;

    /**
     * What the message of an error says when its class does not: the HTTP/2 stream or the
     * connection which a request was sent through was closed.
     */
    private static final List<String> TRANSIENT_MESSAGES = List.of("unexpected end of stream",
            "stream was reset", "connection reset", "connection shutdown", "connection closed");

    private final int maxAttempts;
    private final long baseDelayMilliseconds;
    @Nonnull
    private final Sleeper sleeper;
    @Nonnull
    private final DoubleSupplier jitter;

    /**
     * @param maxAttempts           how many times a request is sent at most, including the first
     * @param baseDelayMilliseconds how long to wait after the first failure, which is doubled
     *                              after each further one
     * @param sleeper               what waits
     * @param jitter                supplies numbers from 0 (inclusive) to 1 (exclusive), which
     *                              make the delay between half and one and a half times as long
     *                              so that clients which failed together do not retry together
     */
    YoutubeRetry(final int maxAttempts, final long baseDelayMilliseconds,
                 @Nonnull final Sleeper sleeper, @Nonnull final DoubleSupplier jitter) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("At least one attempt is needed");
        }
        if (baseDelayMilliseconds < 0) {
            throw new IllegalArgumentException("The delay can't be negative");
        }
        this.maxAttempts = maxAttempts;
        this.baseDelayMilliseconds = baseDelayMilliseconds;
        this.sleeper = sleeper;
        this.jitter = jitter;
    }

    /**
     * Runs an attempt with the {@link #DEFAULT} settings.
     */
    static <T> T withRetry(@Nonnull final Attempt<T> attempt)
            throws IOException, ExtractionException {
        return DEFAULT.run(attempt);
    }

    /**
     * Runs an attempt, and runs it again after a pause if it fails with a transient
     * {@link IOException}.
     *
     * @return the result of the first attempt which succeeds
     * @throws IOException         the failure of the last attempt if it is one, or an
     *                             {@link InterruptedIOException} if the thread was interrupted
     *                             while waiting
     * @throws ExtractionException a failure of the attempt which is not an {@link IOException},
     *                             which is never repeated
     */
    <T> T run(@Nonnull final Attempt<T> attempt) throws IOException, ExtractionException {
        for (int attemptNumber = 1; ; attemptNumber++) {
            try {
                return attempt.run();
            } catch (final IOException e) {
                if (attemptNumber >= maxAttempts || Thread.currentThread().isInterrupted()
                        || !isTransient(e)) {
                    throw e;
                }
                pause(attemptNumber);
            }
        }
    }

    private void pause(final int failedAttempts) throws InterruptedIOException {
        final double factor = 0.5 + jitter.getAsDouble();
        final long delay = Math.round(baseDelayMilliseconds * (1L << (failedAttempts - 1))
                * factor);
        try {
            sleeper.sleep(delay);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while waiting to send a request again");
        }
    }

    /**
     * Turns the answer of a server which failed into an exception which makes the request be
     * sent again, as the answer of a failed server is not worth reading.
     *
     * @param response the answer to a request
     * @return {@code response} if it is not a server error
     * @throws TransientServerException if the status code is 5xx
     */
    @Nonnull
    static Response checkServerError(@Nonnull final Response response)
            throws TransientServerException {
        final int code = response.responseCode();
        if (code >= 500 && code < 600) {
            throw new TransientServerException("YouTube answered with the server error " + code
                    + " " + response.responseMessage());
        }
        return response;
    }

    /**
     * Tells whether sending the request again might work.
     */
    static boolean isTransient(@Nonnull final IOException exception) {
        Throwable current = exception;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH;
             depth++, current = current.getCause()) {
            if (current instanceof TransientServerException
                    || current instanceof SocketTimeoutException
                    || current instanceof EOFException
                    || current instanceof SSLException) {
                return true;
            }
            // Waiting does not make a network, a route or a server appear. A timeout, which is
            // also an InterruptedIOException, was dealt with above.
            if (current instanceof UnknownHostException
                    || current instanceof ConnectException
                    || current instanceof NoRouteToHostException
                    || current instanceof InterruptedIOException) {
                return false;
            }
            if (current instanceof SocketException) {
                return true;
            }

            final String message = current.getMessage();
            if (message != null) {
                final String lowerCaseMessage = message.toLowerCase(Locale.ROOT);
                if (TRANSIENT_MESSAGES.stream().anyMatch(lowerCaseMessage::contains)) {
                    return true;
                }
            }
        }
        return false;
    }
}
