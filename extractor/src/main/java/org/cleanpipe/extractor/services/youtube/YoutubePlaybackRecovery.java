package org.cleanpipe.extractor.services.youtube;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.Duration;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Remembers rejected media clients briefly, so fresh extraction can walk through alternatives. */
public final class YoutubePlaybackRecovery {
    private static final int MAX_VIDEOS = 128;
    private static final long TTL_NANOS = Duration.ofMinutes(10).toNanos();
    private static final Map<String, Failure> FAILURES = new LinkedHashMap<>();

    private static final class Failure {
        private final EnumSet<YoutubePlayerClient> clients =
                EnumSet.noneOf(YoutubePlayerClient.class);
        @Nullable
        private YoutubePlayerClient lastClient;
        private boolean unknownClientRejected;
        private long lastTime;
    }

    private YoutubePlaybackRecovery() { }

    /**
     * @param videoId the video whose media request was rejected
     * @param mediaUrl the rejected media URL, used only to identify its client, never stored
     * @return true if a fresh extraction with another client is allowed; false if this client was
     * already rejected during the retry cooldown
     */
    public static synchronized boolean reportFailure(@Nonnull final String videoId,
                                                     @Nonnull final String mediaUrl) {
        return reportFailure(videoId, mediaUrl, Collections.emptyList());
    }

    /**
     * @param videoId the video whose media request was rejected
     * @param mediaUrl the rejected media URL, used only to identify its client, never stored
     * @param fallbackUrls active stream URLs to inspect if {@code mediaUrl} does not identify a
     * client (for example after a redirect or on a manifest/container parse error)
     * @return true if a fresh extraction with another client is allowed; false if this client was
     * already rejected during the retry cooldown
     */
    public static synchronized boolean reportFailure(@Nonnull final String videoId,
                                                     @Nonnull final String mediaUrl,
                                                     @Nonnull final List<String> fallbackUrls) {
        YoutubePlayerClient client =
                YoutubePlayerClient.ofStreamingUrl(mediaUrl).orElse(null);
        if (client == null) {
            for (final String candidate : fallbackUrls) {
                if (candidate == null || candidate.isEmpty()) {
                    continue;
                }
                client = YoutubePlayerClient.ofStreamingUrl(candidate).orElse(null);
                if (client != null) {
                    break;
                }
            }
        }
        final long now = System.nanoTime();
        Failure entry = FAILURES.get(videoId);
        if (entry != null && now - entry.lastTime >= TTL_NANOS) {
            FAILURES.remove(videoId);
            entry = null;
        }
        if (entry == null) {
            entry = new Failure();
            FAILURES.put(videoId, entry);
        }
        if (client != null) {
            if (entry.clients.contains(client)) {
                return false;
            }
            entry.clients.add(client);
            entry.lastClient = client;
            YoutubeStreamHelper.recordMediaFailure(client);
        } else {
            if (entry.unknownClientRejected) {
                return false;
            }
            entry.unknownClientRejected = true;
            entry.lastClient = null;
        }
        entry.lastTime = now;
        while (FAILURES.size() > MAX_VIDEOS) {
            FAILURES.remove(FAILURES.keySet().iterator().next());
        }
        if (client == YoutubePlayerClient.WEB_SAFARI) {
            YoutubeSafariHls.reportPlaybackFailure(videoId);
        }
        final YoutubePlayerClient resolvedClient = client;
        YoutubeDiagnostics.log(() -> "YouTube media rejected"
                + (resolvedClient != null ? " (" + resolvedClient.name() + ")" : "")
                + "; fetching a fresh playback route");
        return true;
    }

    static synchronized boolean hasFailure(@Nonnull final String videoId) {
        final Failure failure = FAILURES.get(videoId);
        if (failure == null) {
            return false;
        }
        if (System.nanoTime() - failure.lastTime >= TTL_NANOS) {
            FAILURES.remove(videoId);
            return false;
        }
        return true;
    }

    @Nullable
    static synchronized YoutubePlayerClient rejectedClient(@Nonnull final String videoId) {
        return hasFailure(videoId) ? FAILURES.get(videoId).lastClient : null;
    }

    @Nonnull
    static synchronized Set<YoutubePlayerClient> rejectedClients(@Nonnull final String videoId) {
        if (!hasFailure(videoId)) {
            return Collections.emptySet();
        }
        final Failure failure = FAILURES.get(videoId);
        return failure.clients.isEmpty()
                ? Collections.emptySet()
                : Collections.unmodifiableSet(EnumSet.copyOf(failure.clients));
    }

    public static synchronized void clearFailures() {
        FAILURES.clear();
        YoutubeSafariHls.clearPlaybackFailures();
    }
}
