package org.cleanpipe.extractor.services.youtube;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import org.cleanpipe.extractor.MediaFormat;
import org.cleanpipe.extractor.downloader.Response;
import org.cleanpipe.extractor.exceptions.ExtractionException;
import org.cleanpipe.extractor.exceptions.ParsingException;
import org.cleanpipe.extractor.localization.Localization;
import org.cleanpipe.extractor.stream.DeliveryMethod;
import org.cleanpipe.extractor.stream.Stream;
import org.cleanpipe.extractor.stream.VideoStream;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.cleanpipe.extractor.NewPipe.getDownloader;

/**
 * The combined video and audio HLS streams returned to signed-in Safari sessions.
 * Browser progressive formats are deliberately not used: they can require a proof of origin.
 */
public final class YoutubeSafariHls {
    private static final String STREAMS_KEY = "cleanpipeSafariHls";
    private static final String STREAM_ID_PREFIX = "web-safari-hls-";
    private static final String VARIANT_TAG = "#EXT-X-STREAM-INF:";
    private static final Pattern ATTRIBUTE =
            Pattern.compile("(?:^|,)\\s*([a-zA-Z0-9_-]+)=(?:\"([^\"]*)\"|([^,]*))");
    private static final Pattern PATH_N = Pattern.compile("/n/([^/]+)(?=/|$)");
    private static final int MAX_FAILED_VIDEOS = 128;
    private static final long FAILURE_TTL_NANOS = Duration.ofMinutes(10).toNanos();
    private static final Map<String, Long> PLAYBACK_FAILURES = new LinkedHashMap<>();

    private YoutubeSafariHls() {
    }

    /**
     * Read the HLS master before accepting Safari, so a missing or unusable master falls back
     * to Studio during extraction. Requests to media hosts do not carry account cookies.
     */
    static void prepare(@Nonnull final String videoId,
                        @Nonnull final JsonObject streamingData,
                        @Nonnull final String userAgent,
                        @Nonnull final Localization localization)
            throws IOException, ExtractionException {
        final String originalUrl = streamingData.getString("hlsManifestUrl", "");
        if (originalUrl.isEmpty()) {
            throw new ParsingException("Safari did not return an HLS manifest");
        }
        final Map<String, String> solvedN = new HashMap<>();
        final String manifestUrl = solveUrl(videoId, originalUrl, solvedN);
        // Match the account player request: retry transient network/server failures instead of
        // abandoning Safari for Studio on a single reset keep-alive connection or a 5xx.
        final Response response = YoutubeRetry.withRetry(() -> YoutubeRetry.checkServerError(
                getDownloader().get(manifestUrl, Map.of(
                        "User-Agent", List.of(userAgent),
                        "Origin", List.of(YoutubeAuth.YOUTUBE_ORIGIN),
                        "Referer", List.of(YoutubeAuth.YOUTUBE_ORIGIN + "/")), localization)));
        response.ensureSuccessResponseCode();
        final String baseUrl = response.latestUrl() == null || response.latestUrl().isEmpty()
                ? manifestUrl : response.latestUrl();
        final JsonArray variants = parseMaster(videoId, baseUrl, response.responseBody(), solvedN);
        if (variants.isEmpty()) {
            throw new ParsingException("Safari HLS has no supported combined streams");
        }
        // Avoid exposing progressive or SABR formats whose addresses cannot be played here.
        streamingData.remove("formats");
        streamingData.remove("adaptiveFormats");
        streamingData.remove("dashManifestUrl");
        streamingData.put("hlsManifestUrl", baseUrl);
        streamingData.put(STREAMS_KEY, variants);
        YoutubeDiagnostics.log(() -> "WEB_SAFARI: selected HLS with " + variants.size()
                + " combined video qualities");
    }

    @Nonnull
    private static JsonArray parseMaster(@Nonnull final String videoId,
                                         @Nonnull final String manifestUrl,
                                         @Nullable final String manifest,
                                         @Nonnull final Map<String, String> solvedN)
            throws ParsingException {
        if (manifest == null) {
            throw new ParsingException("Safari returned an empty HLS manifest");
        }
        final String text = manifest.startsWith("\uFEFF") ? manifest.substring(1) : manifest;
        if (!text.trim().startsWith("#EXTM3U")) {
            throw new ParsingException("Safari did not return an HLS playlist");
        }
        final String[] lines = text.split("\\r?\\n");
        final Set<String> externalAudioGroups = new HashSet<>();
        for (final String raw : lines) {
            final String line = raw.trim();
            if (line.startsWith("#EXT-X-SESSION-KEY:") || line.startsWith("#EXT-X-KEY:")) {
                final Map<String, String> attrs = attributes(line.substring(line.indexOf(':') + 1));
                if (!"NONE".equalsIgnoreCase(attrs.get("METHOD"))) {
                    throw new ParsingException("Safari returned protected HLS streams");
                }
            }
            if (line.startsWith("#EXT-X-MEDIA:")) {
                final Map<String, String> attrs = attributes(line.substring(line.indexOf(':') + 1));
                // Any declared audio group means the rendition needs a separate audio track. Even
                // without a URI the group is external audio, not a combined video+audio stream.
                if ("AUDIO".equalsIgnoreCase(attrs.get("TYPE"))) {
                    final String groupId = attrs.get("GROUP-ID");
                    if (groupId != null) {
                        externalAudioGroups.add(groupId);
                    }
                }
            }
        }
        final URI baseUri;
        try {
            baseUri = URI.create(manifestUrl);
        } catch (final IllegalArgumentException e) {
            throw new ParsingException("Safari returned an invalid manifest URL", e);
        }
        final JsonArray variants = new JsonArray();
        final Set<String> seenUrls = new HashSet<>();
        Map<String, String> pending = null;
        for (final String raw : lines) {
            final String line = raw.trim();
            if (line.startsWith(VARIANT_TAG)) {
                pending = attributes(line.substring(VARIANT_TAG.length()));
                continue;
            }
            if (line.isEmpty() || line.startsWith("#") || pending == null) {
                continue;
            }
            final Map<String, String> attrs = pending;
            pending = null;
            // This first implementation only offers combined AVC/AAC renditions. A video-only
            // rendition with an external audio group must not be offered as combined playback.
            final String codecs = attrs.getOrDefault("CODECS", "")
                    .toLowerCase(java.util.Locale.ROOT);
            final String audio = attrs.get("AUDIO");
            if ((audio != null && externalAudioGroups.contains(audio))
                    || !(codecs.contains("avc1") || codecs.contains("avc3"))
                    || !codecs.contains("mp4a")) {
                continue;
            }
            final String[] resolution = attrs.getOrDefault("RESOLUTION", "").split("[xX]");
            if (resolution.length != 2) {
                continue;
            }
            try {
                final int width = Integer.parseInt(resolution[0]);
                final int height = Integer.parseInt(resolution[1]);
                double fps = 30.0;
                final String frameRateStr = attrs.get("FRAME-RATE");
                if (frameRateStr != null && !frameRateStr.isEmpty()) {
                    try {
                        final double parsedFps = Double.parseDouble(frameRateStr);
                        if (Double.isFinite(parsedFps) && parsedFps > 0) {
                            fps = parsedFps;
                        }
                    } catch (final NumberFormatException ignored) {
                        // Keep default 30 fps
                    }
                }
                if (width <= 0 || height <= 0 || !Double.isFinite(fps) || fps <= 0) {
                    continue;
                }
                final String url = solveUrl(videoId, baseUri.resolve(line).toString(), solvedN);
                final String scheme = URI.create(url).getScheme();
                if (!("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
                        || !seenUrls.add(url)) {
                    continue;
                }
                final int tier = canonicalResolutionTier(width, height);
                final long roundedFps = Math.round(fps);
                final JsonObject variant = new JsonObject();
                variant.put("url", url);
                variant.put("resolution", tier + "p"
                        + (roundedFps > 30 ? Long.toString(roundedFps) : ""));
                variants.add(variant);
            } catch (final IllegalArgumentException | ParsingException ignored) {
                // One malformed rendition does not prevent using the others.
            }
        }
        return variants;
    }

    private static final int[] STANDARD_TIERS = {144, 240, 360, 480, 720, 1080, 1440, 2160, 4320};

    /**
     * Maps raw HLS frame dimensions (including cropped, 4:3, 21:9, or vertical streams like
     * 842x474 or 630x354) to standard YouTube quality tiers (e.g. 480p, 360p).
     */
    static int canonicalResolutionTier(final int width, final int height) {
        final int shortSide = Math.min(width, height);
        final int longSide = Math.max(width, height);
        final int effective = Math.max(shortSide, (int) Math.round(longSide * 9.0 / 16.0));
        for (final int tier : STANDARD_TIERS) {
            final int tolerance = Math.max(12, tier / 10);
            if (Math.abs(effective - tier) <= tolerance) {
                return tier;
            }
        }
        return effective;
    }

    @Nonnull
    private static Map<String, String> attributes(@Nonnull final String text) {
        final Map<String, String> result = new HashMap<>();
        final Matcher matcher = ATTRIBUTE.matcher(text);
        while (matcher.find()) {
            result.put(matcher.group(1).toUpperCase(java.util.Locale.ROOT),
                    matcher.group(2) != null ? matcher.group(2) : matcher.group(3));
        }
        return result;
    }

    @Nonnull
    private static String solveUrl(@Nonnull final String videoId,
                                    @Nonnull final String url,
                                    @Nonnull final Map<String, String> solvedN)
            throws ParsingException {
        try {
            final URI uri = URI.create(url);
            if (uri.getHost() == null || !("https".equalsIgnoreCase(uri.getScheme())
                    || "http".equalsIgnoreCase(uri.getScheme()))) {
                throw new ParsingException("Safari returned an invalid HLS address");
            }
        } catch (final IllegalArgumentException e) {
            throw new ParsingException("Safari returned a malformed HLS address", e);
        }
        String solved = url;
        final String queryN = YoutubeThrottlingParameterUtils
                .getThrottlingParameterFromStreamingUrl(url);
        if (queryN != null && !solvedN.containsValue(queryN)) {
            final String answer = solvedN.get(queryN);
            if (answer != null) {
                solved = YoutubeThrottlingParameterUtils.replaceThrottlingParameter(url, answer);
            } else {
                solved = YoutubeJavaScriptPlayerManager
                        .getUrlWithThrottlingParameterDeobfuscated(videoId, url);
                final String deobfuscated = YoutubeThrottlingParameterUtils
                        .getThrottlingParameterFromStreamingUrl(solved);
                if (deobfuscated != null) {
                    solvedN.put(queryN, deobfuscated);
                }
            }
        }
        // Relative child playlists can inherit an already solved n from the master.
        final String path;
        try {
            path = URI.create(solved).getRawPath();
        } catch (final IllegalArgumentException e) {
            throw new ParsingException("Safari returned a malformed HLS address", e);
        }
        if (path != null) {
            // Walk every /n/<challenge> segment and replace each using its real match position.
            // indexOf(oldPart) could hit an earlier, already-solved occurrence and corrupt it,
            // and only the first match was handled before, leaving later challenges unsolved.
            final Matcher matcher = PATH_N.matcher(path);
            final StringBuilder rebuilt = new StringBuilder(path.length());
            int cursor = 0;
            while (matcher.find()) {
                final String challenge = matcher.group(1);
                String answer = solvedN.get(challenge);
                if (answer == null && !solvedN.containsValue(challenge)) {
                    answer = solvePathChallenge(videoId, challenge);
                    if (answer != null) {
                        solvedN.put(challenge, answer);
                    }
                }
                if (answer == null) {
                    // Leave this segment untouched and keep scanning the others.
                    continue;
                }
                rebuilt.append(path, cursor, matcher.start()).append("/n/").append(answer);
                cursor = matcher.end();
            }
            if (cursor > 0) {
                rebuilt.append(path, cursor, path.length());
                final String newPath = rebuilt.toString();
                if (!newPath.equals(path)) {
                    // The raw path is a substring of the URL. Guard against a (theoretically
                    // impossible) non-match so a malformed URL can never be mangled.
                    final int pathStart = solved.indexOf(path);
                    if (pathStart >= 0) {
                        solved = solved.substring(0, pathStart) + newPath
                                + solved.substring(pathStart + path.length());
                    }
                }
            }
        }
        return solved;
    }

    /** Solves one {@code /n/} path challenge via the JavaScript player, or returns null. */
    @Nullable
    private static String solvePathChallenge(@Nonnull final String videoId,
                                             @Nonnull final String challenge)
            throws ParsingException {
        final String answerUrl = YoutubeJavaScriptPlayerManager
                .getUrlWithThrottlingParameterDeobfuscated(videoId,
                        "https://www.youtube.com/?n=" + challenge);
        final String deobfuscated = YoutubeThrottlingParameterUtils
                .getThrottlingParameterFromStreamingUrl(answerUrl);
        if (deobfuscated != null) {
            return deobfuscated;
        }
        final int idx = answerUrl.indexOf("?n=");
        return idx >= 0 ? answerUrl.substring(idx + 3) : null;
    }

    /**
     * @param streamingData the prepared player streaming data
     * @return the combined HLS variants, ready for quality selection and background playback
     */
    @Nonnull
    public static List<VideoStream> getVideoStreams(@Nullable final JsonObject streamingData) {
        final List<VideoStream> streams = new ArrayList<>();
        if (streamingData == null) {
            return streams;
        }
        final JsonArray variants = streamingData.getArray(STREAMS_KEY);
        if (variants == null) {
            return streams;
        }
        for (int i = 0; i < variants.size(); i++) {
            final JsonObject variant = variants.getObject(i);
            if (variant == null) {
                continue;
            }
            final String url = variant.getString("url");
            final String resolution = variant.getString("resolution", "");
            if (url == null || url.isEmpty()) {
                continue;
            }
            streams.add(new VideoStream.Builder()
                    .setId(STREAM_ID_PREFIX + i)
                    .setContent(url, true)
                    .setMediaFormat(MediaFormat.MPEG_4)
                    .setDeliveryMethod(DeliveryMethod.HLS)
                    .setManifestUrl(streamingData.getString("hlsManifestUrl", ""))
                    .setResolution(resolution)
                    .setIsVideoOnly(false)
                    .build());
        }
        return streams;
    }

    /**
     * @param stream a stream offered by the extractor
     * @return whether it needs Safari's HTTP playback settings
     */
    public static boolean isStream(@Nonnull final Stream stream) {
        return stream.getId() != null
                && stream.getId().startsWith(STREAM_ID_PREFIX)
                && stream.getDeliveryMethod() == DeliveryMethod.HLS;
    }

    /**
     * @param videoId the video whose Safari playback was refused
     * @return true only for the first failure in the cooldown, allowing one Studio retry
     */
    public static synchronized boolean reportPlaybackFailure(@Nonnull final String videoId) {
        if (hasPlaybackFailure(videoId)) {
            return false;
        }
        PLAYBACK_FAILURES.put(videoId, System.nanoTime());
        while (PLAYBACK_FAILURES.size() > MAX_FAILED_VIDEOS) {
            PLAYBACK_FAILURES.remove(PLAYBACK_FAILURES.keySet().iterator().next());
        }
        YoutubeDiagnostics.log(() -> "WEB_SAFARI: playback rejected; retrying with Studio");
        return true;
    }

    static synchronized boolean hasPlaybackFailure(@Nonnull final String videoId) {
        final Long failedAt = PLAYBACK_FAILURES.get(videoId);
        if (failedAt == null) {
            return false;
        }
        if (System.nanoTime() - failedAt >= FAILURE_TTL_NANOS) {
            PLAYBACK_FAILURES.remove(videoId);
            return false;
        }
        return true;
    }

    static synchronized void clearPlaybackFailures() {
        PLAYBACK_FAILURES.clear();
    }
}
