package org.schabi.newpipe.extractor.services.youtube;

import org.schabi.newpipe.extractor.exceptions.ExtractionException;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs the independent network requests of a YouTube extraction in parallel.
 *
 * <p>
 * This is an internal helper of the YouTube service, public only so that its extractors can use
 * it. It is not part of the extractor API.
 * </p>
 *
 * <p>
 * The threads are daemon threads which are released when idle, so the pool costs nothing while
 * the extractor is not used and never keeps a process alive.
 * </p>
 *
 * <p>
 * The {@link org.schabi.newpipe.extractor.downloader.Downloader} in use must be safe to call from
 * multiple threads, as it is for any HTTP client with a connection pool such as OkHttp.
 * </p>
 */
public final class YoutubeBackgroundExecutor {

    private static final int MAX_THREADS = 8;
    private static final long IDLE_TIMEOUT_SECONDS = 30;

    private static final AtomicInteger THREAD_COUNTER = new AtomicInteger();

    private static final ThreadPoolExecutor EXECUTOR = createExecutor();

    private YoutubeBackgroundExecutor() {
    }

    private static ThreadPoolExecutor createExecutor() {
        final ThreadPoolExecutor executor = new ThreadPoolExecutor(
                MAX_THREADS, MAX_THREADS, IDLE_TIMEOUT_SECONDS, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                runnable -> {
                    final Thread thread = new Thread(runnable,
                            "CleanPipeExtractor-YouTube-" + THREAD_COUNTER.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    /**
     * Starts a task on a background thread.
     *
     * @param task what to run
     * @param <T>  the type of the result
     * @return a {@link Future} to pass to {@link #await(Future)}
     */
    @Nonnull
    public static <T> Future<T> submit(@Nonnull final Callable<T> task) {
        return EXECUTOR.submit(task);
    }

    /**
     * Waits for a task started with {@link #submit(Callable)}, and rethrows its failure as if it
     * had run on the calling thread.
     *
     * @param future the task to wait for
     * @param <T>    the type of the result
     * @return the result of the task
     * @throws IOException         if the task failed with one, or if this thread was interrupted
     * @throws ExtractionException if the task failed with one
     */
    public static <T> T await(@Nonnull final Future<T> future)
            throws IOException, ExtractionException {
        try {
            return future.get();
        } catch (final InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while waiting for a YouTube request");
        } catch (final ExecutionException e) {
            final Throwable cause = e.getCause();
            if (cause instanceof IOException) {
                throw (IOException) cause;
            } else if (cause instanceof ExtractionException) {
                throw (ExtractionException) cause;
            } else if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            } else if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new ExtractionException("A YouTube request failed unexpectedly", cause);
        }
    }

    /**
     * Cancels tasks which are no longer needed, for example because another request which they
     * depend on failed. Does nothing for tasks which are already done.
     *
     * @param futures the tasks to cancel
     */
    public static void cancelAll(@Nonnull final Future<?>... futures) {
        for (final Future<?> future : futures) {
            future.cancel(true);
        }
    }
}
