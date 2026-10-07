package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;

class YoutubeRetryTest {

    private final List<Long> sleeps = new ArrayList<>();
    private double jitter = 0.5; // A factor of exactly 1
    private final YoutubeRetry retry = new YoutubeRetry(3, 250, sleeps::add, () -> jitter);

    @AfterEach
    void clearInterruption() {
        // Tests which interrupt the thread must not affect the others
        Thread.interrupted();
    }

    /** Fails with the given exceptions, then succeeds. */
    private static final class Flaky implements YoutubeRetry.Attempt<String> {
        private final List<Exception> failures;
        final AtomicInteger calls = new AtomicInteger();

        Flaky(final Exception... failures) {
            this.failures = List.of(failures);
        }

        @Override
        public String run() throws IOException, ParsingException {
            final int call = calls.getAndIncrement();
            if (call < failures.size()) {
                final Exception failure = failures.get(call);
                if (failure instanceof IOException) {
                    throw (IOException) failure;
                }
                throw (ParsingException) failure;
            }
            return "done";
        }
    }

    @Test
    void successIsReturnedWithoutWaiting() throws Exception {
        final Flaky attempt = new Flaky();

        assertEquals("done", retry.run(attempt));
        assertEquals(1, attempt.calls.get());
        assertTrue(sleeps.isEmpty());
    }

    @Test
    void transientFailureIsRepeatedAfterAPause() throws Exception {
        final Flaky attempt = new Flaky(new SocketTimeoutException("timeout"));

        assertEquals("done", retry.run(attempt));
        assertEquals(2, attempt.calls.get());
        assertEquals(List.of(250L), sleeps);
    }

    @Test
    void thePauseDoublesAfterEachFailure() throws Exception {
        final Flaky attempt = new Flaky(new SocketException("Connection reset"),
                new SocketException("Connection reset"));

        assertEquals("done", retry.run(attempt));
        assertEquals(List.of(250L, 500L), sleeps);
    }

    @Test
    void lastFailureIsThrownAfterTheLastAttempt() {
        final SocketException last = new SocketException("Connection reset by peer");
        final Flaky attempt = new Flaky(new SocketException("first"),
                new SocketException("second"), last, new SocketException("never"));

        final IOException thrown = assertThrows(IOException.class, () -> retry.run(attempt));

        assertSame(last, thrown);
        assertEquals(3, attempt.calls.get());
        assertEquals(2, sleeps.size());
    }

    @Test
    void jitterChangesThePauseBetweenHalfAndOneAndAHalfTimes() throws Exception {
        jitter = 0.0;
        retry.run(new Flaky(new SocketException("a")));
        jitter = 0.999999;
        retry.run(new Flaky(new SocketException("a")));

        assertEquals(125L, sleeps.get(0));
        assertEquals(375L, sleeps.get(1));
    }

    @Test
    void failureWhichWaitingDoesNotFixIsThrownAtOnce() {
        for (final IOException failure : List.of(new UnknownHostException("youtube.com"),
                new ConnectException("refused"), new NoRouteToHostException("no route"),
                new InterruptedIOException("cancelled"), new IOException("something else"))) {
            final Flaky attempt = new Flaky(failure);

            assertSame(failure, assertThrows(IOException.class, () -> retry.run(attempt)));
            assertEquals(1, attempt.calls.get());
        }
        assertTrue(sleeps.isEmpty());
    }

    @Test
    void extractionFailureIsNeverRepeated() {
        final ParsingException failure = new ParsingException("bad json");
        final Flaky attempt = new Flaky(failure);

        assertSame(failure, assertThrows(ParsingException.class, () -> retry.run(attempt)));
        assertEquals(1, attempt.calls.get());
    }

    @Test
    void rateLimitIsNeverRepeated() {
        final YoutubeRetry.Attempt<String> attempt = () -> {
            throw new ReCaptchaException("rate limited", "https://youtube.com");
        };

        assertThrows(ReCaptchaException.class, () -> retry.run(attempt));
        assertTrue(sleeps.isEmpty());
    }

    @Test
    void interruptedThreadDoesNotRepeat() {
        Thread.currentThread().interrupt();
        final Flaky attempt = new Flaky(new SocketException("Connection reset"));

        assertThrows(SocketException.class, () -> retry.run(attempt));
        assertEquals(1, attempt.calls.get());
        assertTrue(sleeps.isEmpty());
    }

    @Test
    void interruptionWhileWaitingStopsAndKeepsTheInterruption() {
        final YoutubeRetry interrupted = new YoutubeRetry(3, 250, milliseconds -> {
            throw new InterruptedException();
        }, () -> 0.5);
        final Flaky attempt = new Flaky(new SocketException("Connection reset"));

        assertThrows(InterruptedIOException.class, () -> interrupted.run(attempt));
        assertTrue(Thread.currentThread().isInterrupted());
        assertEquals(1, attempt.calls.get());
    }

    @Test
    void singleAttemptNeverRepeats() {
        final YoutubeRetry once = new YoutubeRetry(1, 250, sleeps::add, () -> 0.5);
        final Flaky attempt = new Flaky(new SocketException("Connection reset"));

        assertThrows(SocketException.class, () -> once.run(attempt));
        assertEquals(1, attempt.calls.get());
    }

    @Test
    void settingsAreValidated() {
        assertThrows(IllegalArgumentException.class,
                () -> new YoutubeRetry(0, 250, sleeps::add, () -> 0.5));
        assertThrows(IllegalArgumentException.class,
                () -> new YoutubeRetry(3, -1, sleeps::add, () -> 0.5));
    }

    // What is transient

    @Test
    void connectionAndTransportFailuresAreTransient() {
        assertTrue(YoutubeRetry.isTransient(new SocketTimeoutException("Read timed out")));
        assertTrue(YoutubeRetry.isTransient(new SocketException("Connection reset")));
        assertTrue(YoutubeRetry.isTransient(new SocketException("Broken pipe")));
        assertTrue(YoutubeRetry.isTransient(new EOFException()));
        assertTrue(YoutubeRetry.isTransient(new SSLException("Connection closed by peer")));
        assertTrue(YoutubeRetry.isTransient(new SSLHandshakeException("Handshake failed")));
        assertTrue(YoutubeRetry.isTransient(new YoutubeRetry.TransientServerException("503")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"unexpected end of stream on https://youtubei.googleapis.com/...",
            "stream was reset: NO_ERROR", "stream was reset: REFUSED_STREAM",
            "ConnectionShutdownException: connection shutdown", "Connection reset",
            "Connection closed by peer"})
    void messagesOfClosedStreamsAndConnectionsAreTransient(final String message) {
        assertTrue(YoutubeRetry.isTransient(new IOException(message)));
    }

    @Test
    void causesAreConsidered() {
        assertTrue(YoutubeRetry.isTransient(new IOException("wrapper",
                new SocketTimeoutException("timeout"))));
        assertFalse(YoutubeRetry.isTransient(new IOException("wrapper",
                new UnknownHostException("youtube.com"))));
    }

    @Test
    void unrelatedFailuresAreNotTransient() {
        assertFalse(YoutubeRetry.isTransient(new IOException("No mock for this request")));
        assertFalse(YoutubeRetry.isTransient(new IOException()));
        assertFalse(YoutubeRetry.isTransient(new IOException("a", new IOException("b"))));
    }

    // Server errors

    private static Response answer(final int code) {
        return new Response(code, "message", Map.of(), "{}", "https://youtube.com/");
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503, 504, 599})
    void serverErrorsMakeTheRequestBeRepeated(final int code) {
        final YoutubeRetry.TransientServerException exception = assertThrows(
                YoutubeRetry.TransientServerException.class,
                () -> YoutubeRetry.checkServerError(answer(code)));

        assertTrue(exception.getMessage().contains(String.valueOf(code)));
        assertInstanceOf(IOException.class, exception);
        assertTrue(YoutubeRetry.isTransient(exception));
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 204, 301, 400, 403, 404, 429, 499, 600})
    void otherAnswersAreLeftAlone(final int code) throws Exception {
        final Response response = answer(code);

        assertSame(response, YoutubeRetry.checkServerError(response));
    }
}
