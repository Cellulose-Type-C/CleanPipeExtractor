package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

class YoutubeBackgroundExecutorTest {

    @Test
    void returnsTheResultOfTheTask() throws Exception {
        assertEquals("done", YoutubeBackgroundExecutor.await(
                YoutubeBackgroundExecutor.submit(() -> "done")));
    }

    @Test
    void runsTheTaskOnADaemonThread() throws Exception {
        final Thread thread = YoutubeBackgroundExecutor.await(
                YoutubeBackgroundExecutor.submit(Thread::currentThread));

        assertTrue(thread.isDaemon());
        assertTrue(thread.getName().startsWith("CleanPipeExtractor-YouTube-"));
    }

    @Test
    void rethrowsAnIOExceptionAsIs() {
        final IOException failure = new IOException("offline");

        final Future<Object> future = YoutubeBackgroundExecutor.submit(() -> {
            throw failure;
        });

        assertSame(failure,
                assertThrows(IOException.class, () -> YoutubeBackgroundExecutor.await(future)));
    }

    @Test
    void rethrowsAnExtractionExceptionAsIs() {
        final ParsingException failure = new ParsingException("unexpected");

        final Future<Object> future = YoutubeBackgroundExecutor.submit(() -> {
            throw failure;
        });

        assertSame(failure, assertThrows(ExtractionException.class,
                () -> YoutubeBackgroundExecutor.await(future)));
    }

    @Test
    void rethrowsARuntimeExceptionAsIs() {
        final IllegalStateException failure = new IllegalStateException("bug");

        final Future<Object> future = YoutubeBackgroundExecutor.submit(() -> {
            throw failure;
        });

        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> YoutubeBackgroundExecutor.await(future)));
    }

    @Test
    void wrapsOtherCheckedExceptions() {
        final Exception failure = new Exception("other");

        final Future<Object> future = YoutubeBackgroundExecutor.submit(() -> {
            throw failure;
        });

        final ExtractionException thrown = assertThrows(ExtractionException.class,
                () -> YoutubeBackgroundExecutor.await(future));
        assertSame(failure, thrown.getCause());
    }

    @Test
    void interruptedWaitCancelsTheTaskAndKeepsTheInterruptFlag() throws Exception {
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicBoolean taskInterrupted = new AtomicBoolean();
        final CountDownLatch taskFinished = new CountDownLatch(1);
        final Future<Object> future = YoutubeBackgroundExecutor.submit(() -> {
            started.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (final InterruptedException e) {
                taskInterrupted.set(true);
            } finally {
                taskFinished.countDown();
            }
            return null;
        });
        assertTrue(started.await(10, TimeUnit.SECONDS));

        Thread.currentThread().interrupt();
        try {
            assertInstanceOf(InterruptedIOException.class, assertThrows(IOException.class,
                    () -> YoutubeBackgroundExecutor.await(future)));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            // Clear the flag so that it does not leak into other tests
            Thread.interrupted();
        }

        assertTrue(taskFinished.await(10, TimeUnit.SECONDS));
        assertTrue(taskInterrupted.get());
    }

    @Test
    void cancelAllStopsRunningTasksAndIgnoresFinishedOnes() throws Exception {
        final Future<String> finished = YoutubeBackgroundExecutor.submit(() -> "done");
        YoutubeBackgroundExecutor.await(finished);

        final CountDownLatch started = new CountDownLatch(1);
        final Future<Object> running = YoutubeBackgroundExecutor.submit(() -> {
            started.countDown();
            new CountDownLatch(1).await();
            return null;
        });
        assertTrue(started.await(10, TimeUnit.SECONDS));

        YoutubeBackgroundExecutor.cancelAll(finished, running);

        assertTrue(running.isCancelled());
        assertEquals("done", YoutubeBackgroundExecutor.await(finished));
    }
}
