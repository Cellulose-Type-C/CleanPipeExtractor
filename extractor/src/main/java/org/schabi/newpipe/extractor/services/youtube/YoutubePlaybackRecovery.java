package org.schabi.newpipe.extractor.services.youtube;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** Remembers a rejected media client briefly, so fresh extraction can choose another one. */
public final class YoutubePlaybackRecovery {
    private static final int MAX_VIDEOS = 128;
    private static final long TTL_NANOS = Duration.ofMinutes(10).toNanos();
    private static final Map<String, Failure> FAILURES = new LinkedHashMap<>();

    private record Failure(@Nullable YoutubePlayerClient client, long time) { }

    private YoutubePlaybackRecovery() { }

    /**
     * @param videoId the video whose media request was rejected
     * @param mediaUrl the rejected media URL, used only to identify its client, never stored
     * @return true if one fresh extraction is allowed; false during the retry cooldown
     */
    public static synchronized boolean reportFailure(@Nonnull final String videoId,
                                                      @Nonnull final String mediaUrl) {
        final YoutubePlayerClient client =
                YoutubePlayerClient.ofStreamingUrl(mediaUrl).orElse(null);
        final Failure existing = FAILURES.get(videoId);
        if (existing != null && System.nanoTime() - existing.time() < TTL_NANOS
                && existing.client() == client) {
            return false;
        }
        FAILURES.put(videoId, new Failure(client, System.nanoTime()));
        while (FAILURES.size() > MAX_VIDEOS) {
            FAILURES.remove(FAILURES.keySet().iterator().next());
        }
        if (client == YoutubePlayerClient.WEB_SAFARI) {
            YoutubeSafariHls.reportPlaybackFailure(videoId);
        }
        YoutubeDiagnostics.log(() -> "YouTube media rejected; fetching a fresh playback route");
        return true;
    }

    static synchronized boolean hasFailure(@Nonnull final String videoId) {
        final Failure failure = FAILURES.get(videoId);
        if (failure == null) {
            return false;
        }
        if (System.nanoTime() - failure.time() >= TTL_NANOS) {
            FAILURES.remove(videoId);
            return false;
        }
        return true;
    }

    @Nullable
    static synchronized YoutubePlayerClient rejectedClient(@Nonnull final String videoId) {
        return hasFailure(videoId) ? FAILURES.get(videoId).client() : null;
    }

    public static synchronized void clearFailures() {
        FAILURES.clear();
        YoutubeSafariHls.clearPlaybackFailures();
    }
}
