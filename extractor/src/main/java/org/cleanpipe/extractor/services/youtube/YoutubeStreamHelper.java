package org.cleanpipe.extractor.services.youtube;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonBuilder;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonWriter;
import org.cleanpipe.extractor.downloader.Request;
import org.cleanpipe.extractor.exceptions.AccountTerminatedException;
import org.cleanpipe.extractor.exceptions.AgeRestrictedContentException;
import org.cleanpipe.extractor.exceptions.ContentNotAvailableException;
import org.cleanpipe.extractor.exceptions.ExtractionException;
import org.cleanpipe.extractor.exceptions.GeographicRestrictionException;
import org.cleanpipe.extractor.exceptions.PaidContentException;
import org.cleanpipe.extractor.exceptions.ParsingException;
import org.cleanpipe.extractor.exceptions.PrivateContentException;
import org.cleanpipe.extractor.exceptions.ReCaptchaException;
import org.cleanpipe.extractor.exceptions.SignInConfirmNotBotException;
import org.cleanpipe.extractor.exceptions.YoutubeMusicPremiumContentException;
import org.cleanpipe.extractor.localization.ContentCountry;
import org.cleanpipe.extractor.localization.Localization;
import org.cleanpipe.extractor.utils.JsonUtils;
import org.cleanpipe.extractor.utils.Parser;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Future;

import static org.cleanpipe.extractor.NewPipe.getDownloader;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.CONTENT_CHECK_OK;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.CPN;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.DISABLE_PRETTY_PRINT_PARAMETER;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.RACY_CHECK_OK;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.VIDEO_ID;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.YOUTUBEI_V1_GAPIS_URL;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.YOUTUBEI_V1_URL;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.generateConsentCookie;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.generateContentPlaybackNonce;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.generateTParameter;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.getClientVersion;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.getValidJsonResponseBody;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.getYouTubeHeaders;
import static org.cleanpipe.extractor.services.youtube.YoutubeParsingHelper.prepareJsonBuilder;
import static org.cleanpipe.extractor.utils.Utils.isNullOrEmpty;

public final class YoutubeStreamHelper {

    private static final String PLAYER = "player";
    private static final String PLAYABILITY_STATUS = "playabilityStatus";
    private static final String VIDEO_DETAILS = "videoDetails";
    private static final String STREAMING_DATA = "streamingData";
    private static final String FORMATS = "formats";
    private static final String ADAPTIVE_FORMATS = "adaptiveFormats";
    private static final String HLS_MANIFEST_URL = "hlsManifestUrl";
    private static final String DASH_MANIFEST_URL = "dashManifestUrl";

    /**
     * How long the client chain may keep trying before the best failure known so far is
     * returned: every client can cost up to three requests with their timeouts, so without a
     * budget a connection that stalls (common after a network or VPN change) keeps the user on
     * a spinner for minutes.
     */
    private static final long CLIENT_CHAIN_BUDGET_MS = 45_000;

    /**
     * The playability statuses for which a refusal which says nothing specific may come from the
     * client rather than from the video. Others, such as an upcoming live stream, are about the
     * video.
     */
    private static final Set<String> CLIENT_LEVEL_STATUSES =
            Set.of("UNPLAYABLE", "ERROR", "LOGIN_REQUIRED");

    /**
     * How many times in a row a client must fail, and for how long it is then tried last.
     */
    private static final int CLIENT_FAILURE_THRESHOLD = 3;
    private static final Duration CLIENT_COOLDOWN = Duration.ofMinutes(10);

    private static final YoutubePlayerClientHealth CLIENT_HEALTH =
            new YoutubePlayerClientHealth(CLIENT_FAILURE_THRESHOLD, CLIENT_COOLDOWN,
                    System::nanoTime);

    /**
     * How long a {@code visitorData} is reused. A logged-out visitor keeps the same identity for
     * far longer on the official website, and a value YouTube stops accepting earlier is replaced
     * when its rejection is noticed.
     */
    private static final Duration VISITOR_DATA_TIME_TO_LIVE = Duration.ofHours(1);

    private static final YoutubeVisitorDataCache VISITOR_DATA_CACHE =
            new YoutubeVisitorDataCache(VISITOR_DATA_TIME_TO_LIVE, System::nanoTime);

    /** Streaming proof kept with its own player response, never in global per-video state. */
    public static final String STREAMING_PO_TOKEN = "cleanpipeStreamingPoToken";
    @Nullable
    private static volatile PoTokenProvider poTokenProvider;

    /**
     * @param provider the provider for signed-in web playback, or null to remove it
     */
    public static void setPoTokenProvider(@Nullable final PoTokenProvider provider) {
        poTokenProvider = provider;
    }

    private YoutubeStreamHelper() {
    }

    /**
     * Prepares everything which the first stream extraction would otherwise have to fetch before
     * it can send its requests: the WEB client version and the {@code visitorData} of the clients
     * used to extract streams. It also opens the connections to the hosts used by the requests,
     * if the {@link org.cleanpipe.extractor.downloader.Downloader} reuses them.
     *
     * <p>
     * It is meant to be called once from a background thread when the application starts, so that
     * the first video does not take longer than the following ones. It blocks until all the work
     * is done.
     * </p>
     *
     * @param localization   the localization which the extractions will use
     * @param contentCountry the content country which the extractions will use
     */
    public static void warmUp(@Nonnull final Localization localization,
                              @Nonnull final ContentCountry contentCountry)
            throws IOException, ExtractionException {
        // The WEB client needs the client version before its visitorData can be requested. The
        // VISIONOS one does not depend on anything, so request it in parallel
        final Future<?> webFuture = YoutubeBackgroundExecutor.submit(() -> {
            final InnertubeClientRequestInfo webClientRequestInfo =
                    InnertubeClientRequestInfo.ofWebClient();
            webClientRequestInfo.clientInfo.clientVersion = getClientVersion();
            getVisitorData(webClientRequestInfo, localization, contentCountry,
                    getYouTubeHeaders());
            return null;
        });

        // The connections are opened in parallel too, one to each host which the requests use. The
        // player of the VISIONOS client, which is the first one tried, is on the mobile host
        final Future<?> webConnectionFuture = YoutubeBackgroundExecutor.submit(() -> {
            openConnection(YOUTUBEI_V1_URL);
            return null;
        });
        final Future<?> mobileConnectionFuture = YoutubeBackgroundExecutor.submit(() -> {
            openConnection(YOUTUBEI_V1_GAPIS_URL);
            return null;
        });

        final YoutubePlayerClient primaryMobile = YoutubePlayerClient.getChain().stream()
                .filter(client -> !client.requiresJavaScript())
                .findFirst()
                .orElse(YoutubePlayerClient.ANDROID_VR);

        try {
            getVisitorData(primaryMobile.createRequestInfo(), localization,
                    contentCountry, getPlayerHeaders(primaryMobile, localization));
            YoutubeBackgroundExecutor.await(webFuture);
            YoutubeBackgroundExecutor.await(webConnectionFuture);
            YoutubeBackgroundExecutor.await(mobileConnectionFuture);
        } finally {
            YoutubeBackgroundExecutor.cancelAll(webFuture, webConnectionFuture,
                    mobileConnectionFuture);
        }
    }

    /**
     * Opens a connection to a host with a HEAD request, which asks for no body. The downloader
     * keeps the connection for the requests which follow, as it reads each response to the end,
     * whatever the response is.
     *
     * <p>
     * A failure is not reported: it is only a connection which was not opened early, and the
     * requests which need it report their own failures.
     * </p>
     *
     * @param url the base URL of the requests to the host
     */
    private static void openConnection(@Nonnull final String url) {
        try {
            getDownloader().execute(Request.newBuilder()
                    .httpMethod("HEAD")
                    .url(url)
                    .headers(Map.of("Cookie", List.of(generateConsentCookie())))
                    .build());
        } catch (final IOException | ExtractionException e) {
            // Best effort, see above
        }
    }

    /**
     * Forgets the cached {@code visitorData} values, so that new ones are requested from YouTube.
     */
    public static void clearVisitorDataCache() {
        VISITOR_DATA_CACHE.clear();
    }

    /**
     * Forgets which clients have been failing, so that they are all tried in their normal order.
     */
    public static void clearClientHealth() {
        CLIENT_HEALTH.clear();
    }

    /**
     * Demotes a client whose player response succeeded but whose media URL was rejected
     * (e.g. HTTP 403), so subsequent videos try working clients first.
     */
    static void recordMediaFailure(@Nonnull final YoutubePlayerClient client) {
        CLIENT_HEALTH.markUnhealthy(client);
    }

    @Nonnull
    public static JsonObject getWebMetadataPlayerResponse(
            @Nonnull final Localization localization,
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final String videoId) throws IOException, ExtractionException {
        final InnertubeClientRequestInfo innertubeClientRequestInfo =
                InnertubeClientRequestInfo.ofWebClient();
        innertubeClientRequestInfo.clientInfo.clientVersion = getClientVersion();

        final Map<String, List<String>> headers = getYouTubeHeaders();

        innertubeClientRequestInfo.clientInfo.visitorData = getVisitorData(
                innertubeClientRequestInfo, localization, contentCountry, headers).value();

        final JsonBuilder<JsonObject> builder = prepareJsonBuilder(localization, contentCountry,
                innertubeClientRequestInfo, null);

        addVideoIdCpnAndOkChecks(builder, videoId, null);

        final byte[] body = JsonWriter.string(builder.done())
                .getBytes(StandardCharsets.UTF_8);

        final String url = YOUTUBEI_V1_URL + PLAYER + "?" + DISABLE_PRETTY_PRINT_PARAMETER
                + "&$fields=microformat,videoDetails.thumbnail.thumbnails,"
                + "videoDetails.videoId,paidContentOverlay";

        return JsonUtils.toJsonObject(getValidJsonResponseBody(
                getDownloader().postWithContentTypeJson(
                        url, headers, body, localization)));
    }

    /**
     * The outcome of {@link #getPlayerResponse(ContentCountry, Localization, String)}.
     *
     * @param client         the client which the response comes from: the one whose streams must
     *                       be used on success, or the first one which was tried on failure
     * @param playerResponse the {@code player} response of {@code client}
     * @param cpn            the content playback nonce which was sent to {@code client}, and which
     *                       must be added to its streaming URLs
     * @param failure        {@code null} if the response has streams which can be used, otherwise
     *                       why no client could be used, which is what the caller should throw
     */
    public record PlayerResult(@Nonnull YoutubePlayerClient client,
                               @Nonnull JsonObject playerResponse,
                               @Nonnull String cpn,
                               @Nullable ExtractionException failure) {
    }

    /**
     * How a {@code player} response was found to be unusable.
     *
     * @param exception   what to throw if it is the answer of the last resort
     * @param clientLevel whether another client might get a different answer, as opposed to a
     *                    refusal which comes from the video and which all clients would give
     */
    private record Failure(@Nonnull ExtractionException exception, boolean clientLevel) {
    }

    /**
     * Gets the {@code player} response of a video, trying one client after the other until one
     * returns streams which can be used.
     *
     * <p>
     * A client is only replaced by the next one if it fails in a way which another client may not:
     * a bot check, an answer which only says that the video is unplayable or has an error, a
     * response about another video, or a response without streams. Specific refusals which come
     * from the video, such as an age restriction, a private video or a geographic restriction, are
     * the same for all the clients and are returned at once. So are network errors, for which
     * another client would not help.
     * </p>
     *
     * <p>
     * Refusals which look the same for several clients, such as a bot check or a message saying
     * that the app is outdated, are not taken as coming from the video: they are what this method
     * is made to work around, and another client may well still be served.
     * </p>
     *
     * <p>
     * Clients which have been failing are tried last, see {@link YoutubePlayerClientHealth}.
     * </p>
     *
     * @return the response to use, whose {@link PlayerResult#failure()} is not {@code null} if no
     * client returned streams
     */
    @Nonnull
    public static PlayerResult getPlayerResponse(@Nonnull final ContentCountry contentCountry,
                                                 @Nonnull final Localization localization,
                                                 @Nonnull final String videoId)
            throws IOException, ExtractionException {
        final boolean mediaRejected = YoutubePlaybackRecovery.hasFailure(videoId);
        final Set<YoutubePlayerClient> rejectedClients =
                YoutubePlaybackRecovery.rejectedClients(videoId);
        final List<YoutubePlayerClient> anonymousClients = resolveAnonymousClients();
        final List<YoutubePlayerClient> alternatives = anonymousClients.stream()
                .filter(client -> !rejectedClients.contains(client)).toList();

        if (alternatives.isEmpty() && YoutubeAuth.isSignedIn()
                && YoutubeJavaScriptPlayerManager.isChallengeSolverAvailable()
                && !YoutubePlayerClient.getAccountChain().isEmpty()) {
            // Every anonymous client's media URLs were rejected for this video; a signed-in
            // retry must reach Safari/Studio even for an unrestricted watch page.
            final YoutubePlayerClient lastRejected =
                    YoutubePlaybackRecovery.rejectedClient(videoId);
            final PlayerResult refused = new PlayerResult(
                    lastRejected == null ? YoutubePlayerClient.ANDROID_VR : lastRejected,
                    new JsonObject(), "",
                    new ContentNotAvailableException("YouTube rejected the media request"));
            return getAccountPlayerResponse(refused, YoutubePlayerClient.getAccountChain(),
                    localization, videoId);
        }

        // If every client was rejected (or remote configuration allows only one), refresh once.
        final PlayerResult result = getPlayerResponse(
                alternatives.isEmpty() ? anonymousClients : alternatives,
                CLIENT_HEALTH, contentCountry, localization, videoId);
        if (result.failure() == null) {
            return result;
        }
        if (!canAnAccountHelp(result) && !(mediaRejected && canUseAccountClients())) {
            YoutubeDiagnostics.log(() -> "The clients with an account are not asked: "
                    + (!YoutubeAuth.isSignedIn() ? "nobody is signed in"
                    : !YoutubeJavaScriptPlayerManager.isChallengeSolverAvailable()
                    ? "there is no JavaScript runtime"
                    : YoutubePlayerClient.getAccountChain().isEmpty() ? "they are switched off"
                    : "an account does not change this refusal"));
            return result;
        }

        // The clients which take an account are only asked once the others refused the video
        return getAccountPlayerResponse(result, YoutubePlayerClient.getAccountChain(),
                localization, videoId);
    }

    /**
     * Requests streams for a direct-file download.
     *
     * <p>
     * A file needs streams which are served whole from one address, so {@code WEB_SAFARI}, which
     * only has an HLS playlist of segments, is never asked. The clients which take no account
     * are tried first, as for playback: they return every quality with the video and the audio
     * apart, which the downloader merges. YouTube Studio is only asked when they refuse the
     * video, as it only has the 360p stream with video and audio in one, see
     * {@link YoutubePlayerClient#hasOnlyMuxedFormats()}. A playback failure of the video does not
     * change this, as the downloader refreshes its own links.
     * </p>
     *
     * @param contentCountry the requested country
     * @param localization the requested language
     * @param videoId the video to download
     * @return the player response and any refusal from YouTube
     */
    @Nonnull
    public static PlayerResult getDownloadPlayerResponse(
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final Localization localization,
            @Nonnull final String videoId) throws IOException, ExtractionException {
        final PlayerResult result = getPlayerResponse(resolveAnonymousClients(),
                CLIENT_HEALTH, contentCountry, localization, videoId);
        if (result.failure() == null) {
            return result;
        }

        final List<YoutubePlayerClient> accountClients = YoutubePlayerClient.getAccountChain()
                .stream().filter(client -> client != YoutubePlayerClient.WEB_SAFARI).toList();
        if (accountClients.isEmpty() || !canAnAccountHelp(result)) {
            YoutubeDiagnostics.log(() -> "The download is not asked of the clients with an "
                    + "account: " + (accountClients.isEmpty() ? "none can be saved as a file"
                    : "nobody is signed in, or an account does not change this refusal"));
            return result;
        }
        return getAccountPlayerResponse(result, accountClients, localization, videoId);
    }

    private static boolean canUseWebEmbedded() {
        return YoutubeJavaScriptPlayerManager.isChallengeSolverAvailable();
    }

    private static boolean canUseAnonymousWeb() {
        return poTokenProvider != null
                && YoutubeJavaScriptPlayerManager.isChallengeSolverAvailable();
    }

    private static boolean canUseAccountClients() {
        return YoutubeAuth.isSignedIn()
                && YoutubeJavaScriptPlayerManager.isChallengeSolverAvailable()
                && !YoutubePlayerClient.getAccountChain().isEmpty();
    }

    @Nonnull
    private static List<YoutubePlayerClient> resolveAnonymousClients() {
        final List<YoutubePlayerClient> configured = YoutubePlayerClient.getChain();
        final boolean webEmbeddedAvailable = canUseWebEmbedded();
        final boolean webAvailable = canUseAnonymousWeb();
        final List<YoutubePlayerClient> resolved = new ArrayList<>(configured.size() + 2);
        for (final YoutubePlayerClient client : configured) {
            if (client == YoutubePlayerClient.WEB_EMBEDDED && !webEmbeddedAvailable) {
                continue;
            }
            if (client == YoutubePlayerClient.WEB && !webAvailable) {
                continue;
            }
            resolved.add(client);
        }
        // Keep WEB_EMBEDDED and anonymous WEB+poToken as last-resort fallbacks whenever
        // available, even if a remote config predates them and only lists mobile clients.
        if (webEmbeddedAvailable && !resolved.contains(YoutubePlayerClient.WEB_EMBEDDED)) {
            final int webIndex = resolved.indexOf(YoutubePlayerClient.WEB);
            if (webIndex >= 0) {
                resolved.add(webIndex, YoutubePlayerClient.WEB_EMBEDDED);
            } else {
                resolved.add(YoutubePlayerClient.WEB_EMBEDDED);
            }
        }
        if (webAvailable && !resolved.contains(YoutubePlayerClient.WEB)) {
            resolved.add(YoutubePlayerClient.WEB);
        }
        return resolved.isEmpty() ? configured : resolved;
    }

    /**
     * Tells whether the account of a signed in user can make a difference to a refusal, which
     * needs a user who is signed in and a way to solve the challenges of the clients which take
     * an account.
     */
    private static boolean canAnAccountHelp(@Nonnull final PlayerResult refused) {
        if (!YoutubeAuth.isSignedIn()
                || !YoutubeJavaScriptPlayerManager.isChallengeSolverAvailable()
                || YoutubePlayerClient.getAccountChain().isEmpty()) {
            return false;
        }

        final ExtractionException failure = refused.failure();
        return failure instanceof AgeRestrictedContentException
                || failure instanceof SignInConfirmNotBotException
                || failure instanceof PrivateContentException
                // Members only, which an account may be a member for
                || failure instanceof PaidContentException
                || "LOGIN_REQUIRED".equalsIgnoreCase(refused.playerResponse()
                .getObject(PLAYABILITY_STATUS).getString("status"));
    }

    /**
     * Gets the {@code player} response of a video as the account of the signed in user, after the
     * clients which take no account refused it.
     *
     * <p>
     * The page of the video is requested as the account first. It says whether YouTube takes the
     * cookies for a signed in user and whether the account may watch the video, and it has the
     * session which the requests of the account must agree with, see
     * {@link YoutubeAccountSession}. If the page allows playback or reports an age restriction,
     * the clients which take an account are asked for its streams with that session. YouTube
     * Studio may serve the video even when the watch page reports an age restriction. The
     * challenges of the streams are solved with the JavaScript player.
     * </p>
     *
     * @param refused the answer of the clients which take no account
     * @param clients the clients which take an account, in the order in which they are tried
     * @return the response of the first client which can be used, otherwise {@code refused}, with
     * the reason of the page of the video if it gives one
     */
    @Nonnull
    static PlayerResult getAccountPlayerResponse(@Nonnull final PlayerResult refused,
                                                 @Nonnull final List<YoutubePlayerClient> clients,
                                                 @Nonnull final Localization localization,
                                                 @Nonnull final String videoId)
            throws IOException, ExtractionException {
        final YoutubeAccountSession session;
        try {
            // As the browser of the clients which take an account, which is the same for all
            session = YoutubeAccountSession.fetch(videoId,
                    clients.isEmpty() ? "" : clients.get(0).getUserAgent(localization),
                    localization);
        } catch (final ParsingException e) {
            YoutubeDiagnostics.log(() -> "The page of the video could not be read as the "
                    + "account: " + e.getMessage());
            return refused;
        }
        YoutubeDiagnostics.log(() -> describe(session));

        // The page says it when the cookies are not those of a session any more
        YoutubeAuth.checkSessionIsAccepted(session.playerResponse());
        if (!session.loggedIn()) {
            return refused;
        }

        PlayerResult accountRefusal = refused;
        if (!session.isPlayable()) {
            final Failure pageFailure = findFailure(refused.client(), session.playerResponse(),
                    videoId);
            accountRefusal = pageFailure == null ? refused : new PlayerResult(refused.client(),
                    refused.playerResponse(), refused.cpn(), pageFailure.exception());
            if (pageFailure == null
                    || !(pageFailure.exception() instanceof AgeRestrictedContentException)) {
                return accountRefusal;
            }
            YoutubeDiagnostics.log(() -> "The watch page is age-restricted for the signed in "
                    + "account; trying the account clients");
        }

        final Set<YoutubePlayerClient> rejectedClients =
                YoutubePlaybackRecovery.rejectedClients(videoId);
        for (final YoutubePlayerClient client : clients) {
            if (rejectedClients.contains(client)) {
                YoutubeDiagnostics.log(() -> client.name()
                        + ": skipped after a media request rejection");
                continue;
            }
            if (client == YoutubePlayerClient.WEB_SAFARI
                    && YoutubeSafariHls.hasPlaybackFailure(videoId)) {
                YoutubeDiagnostics.log(() -> "WEB_SAFARI: skipped after a playback failure");
                continue;
            }
            final String cpn = generateContentPlaybackNonce();
            final JsonObject response;
            try {
                response = requestAccountPlayerResponse(client, session, localization,
                        videoId, cpn);
            } catch (final IOException | ExtractionException e) {
                if (client != YoutubePlayerClient.WEB_SAFARI
                        || e instanceof InterruptedIOException
                        || Thread.currentThread().isInterrupted()) {
                    throw e;
                }
                YoutubeDiagnostics.log(() -> "WEB_SAFARI: request failed; trying Studio ("
                        + e.getClass().getSimpleName() + ")");
                continue;
            }
            final Failure failure = findFailure(client, response, videoId);
            YoutubeDiagnostics.log(() -> describe(client, response, failure));
            if (failure != null) {
                continue;
            }
            if (client == YoutubePlayerClient.WEB_SAFARI) {
                try {
                    YoutubeSafariHls.prepare(videoId, response.getObject(STREAMING_DATA),
                            client.getUserAgent(localization), localization);
                    return new PlayerResult(client, response, cpn, null);
                } catch (final IOException | ExtractionException e) {
                    if (e instanceof InterruptedIOException
                            || Thread.currentThread().isInterrupted()) {
                        throw e;
                    }
                    YoutubeDiagnostics.log(() -> "WEB_SAFARI: no usable HLS streams; "
                            + "trying Studio (" + e.getClass().getSimpleName() + ")");
                    continue;
                }
            }
            removeFormatsWithoutAnAddress(response.getObject(STREAMING_DATA));
            if (client.hasOnlyMuxedFormats()) {
                response.getObject(STREAMING_DATA).remove(ADAPTIVE_FORMATS);
                final JsonArray muxed = response.getObject(STREAMING_DATA).getArray(FORMATS);
                if (muxed == null || muxed.isEmpty()) {
                    YoutubeDiagnostics.log(() -> client.getClientName()
                            + ": none of its streams can be played without a proof of origin");
                    continue;
                }
            }

            try {
                // The challenges of all the streams at once, as it takes long to make the player
                // ready for the first, and the streams are not usable without them
                YoutubeJavaScriptPlayerManager.prepareStreamingData(videoId,
                        response.getObject(STREAMING_DATA));
            } catch (final ParsingException e) {
                YoutubeDiagnostics.log(() -> client.getClientName()
                        + ": the challenges of its streams could not be solved: "
                        + e.getMessage());
                continue;
            }

            if (!client.areMuxedFormatsUsable()) {
                response.getObject(STREAMING_DATA).remove(FORMATS);
            }
            return new PlayerResult(client, response, cpn, null);
        }
        return accountRefusal;
    }

    /**
     * Requests the {@code player} response of a client which takes an account, as yt-dlp does.
     *
     * <p>
     * The context of the client is the one which its own page gives to the account, such as the
     * one of YouTube Studio, with the language and the time zone of the extractor, or the one of
     * the client if its page has none. The request has the signature timestamp of the JavaScript
     * player which tells how the streams are scrambled, and the headers of the session which the
     * page of the video gave to the account.
     * </p>
     */
    @Nonnull
    private static JsonObject requestAccountPlayerResponse(
            @Nonnull final YoutubePlayerClient client,
            @Nonnull final YoutubeAccountSession session,
            @Nonnull final Localization localization,
            @Nonnull final String videoId,
            @Nonnull final String cpn) throws IOException, ExtractionException {
        final InnertubeClientRequestInfo info = client.createRequestInfo();
        final String userAgent = client.getUserAgent(localization);

        final JsonObject config = YoutubeAccountSession.fetchClientConfig(
                client.getConfigPageUrl(), userAgent, localization);
        JsonObject context = config.getObject("INNERTUBE_CONTEXT");
        if (context == null) {
            context = new JsonObject();
        }
        JsonObject clientContext = context.getObject("client");
        if (clientContext == null || !clientContext.has("clientName")) {
            clientContext = new JsonObject();
            clientContext.put("clientName", info.clientInfo.clientName);
            clientContext.put("clientVersion", info.clientInfo.clientVersion);
            context.put("client", clientContext);
        }
        // The browser is the one which the streams are requested with, whatever the page says
        clientContext.put("userAgent", userAgent);
        if (client == YoutubePlayerClient.WEB_SAFARI) {
            clientContext.put("clientName", ClientsConstants.WEB_CLIENT_NAME);
            clientContext.put("browserName", "Safari");
            clientContext.put("browserVersion", "15.5");
            clientContext.put("osName", "Macintosh");
            clientContext.put("osVersion", "10_15_7");
        }
        // The body, headers and media proof must describe the same signed-in session.
        clientContext.put("visitorData", session.visitorData());
        clientContext.put("hl", localization.getLanguageCode());
        clientContext.put("timeZone", "UTC");
        clientContext.put("utcOffsetMinutes", 0);

        final JsonObject contentPlaybackContext = new JsonObject();
        contentPlaybackContext.put("html5Preference", "HTML5_PREF_WANTS");
        try {
            contentPlaybackContext.put("signatureTimestamp",
                    YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId));
        } catch (final ParsingException ignored) {
            // The streams which need it are the ones which can't be used, the others are fine
        }
        final JsonObject playbackContext = new JsonObject();
        playbackContext.put("contentPlaybackContext", contentPlaybackContext);

        final JsonObject bodyObject = new JsonObject();
        bodyObject.put("context", context);
        bodyObject.put("videoId", videoId);
        bodyObject.put("cpn", cpn);
        bodyObject.put("playbackContext", playbackContext);
        bodyObject.put("contentCheckOk", true);
        bodyObject.put("racyCheckOk", true);

        final PoTokenResult tokens = client == YoutubePlayerClient.WEB_CREATOR
                ? getAccountPoToken(config, session, videoId) : null;
        if (tokens != null && !isNullOrEmpty(tokens.playerRequestPoToken)) {
            final JsonObject integrity = new JsonObject();
            integrity.put("poToken", tokens.playerRequestPoToken);
            bodyObject.put("serviceIntegrityDimensions", integrity);
        }

        final Object clientId = config.get("INNERTUBE_CONTEXT_CLIENT_NAME");
        final String clientNameHeader = clientId != null && !String.valueOf(clientId).isEmpty()
                ? String.valueOf(clientId) : info.clientInfo.clientId;
        final String clientVersion = clientContext.getString("clientVersion");
        final String clientVersionHeader = !isNullOrEmpty(clientVersion)
                ? clientVersion : info.clientInfo.clientVersion;
        final Map<String, List<String>> headers = new HashMap<>();
        headers.put("X-YouTube-Client-Name", List.of(clientNameHeader));
        headers.put("X-YouTube-Client-Version", List.of(clientVersionHeader));
        if (YoutubeAuth.isSafeHeaderValue(session.visitorData())) {
            headers.put("X-Goog-Visitor-Id", List.of(session.visitorData()));
        }
        headers.put("User-Agent", List.of(userAgent));
        headers.put("Cookie", List.of(generateConsentCookie()));
        final Map<String, List<String>> accountHeaders = YoutubeAuth.addAccount(headers,
                YoutubeAuth.YOUTUBE_ORIGIN, session);

        final byte[] body = JsonWriter.string(bodyObject).getBytes(StandardCharsets.UTF_8);
        final String url = YOUTUBEI_V1_URL + PLAYER + "?" + DISABLE_PRETTY_PRINT_PARAMETER;
        final JsonObject response = YoutubeRetry.withRetry(() ->
                JsonUtils.toJsonObject(getValidJsonResponseBody(
                        YoutubeRetry.checkServerError(getDownloader().postWithContentTypeJson(
                                url, accountHeaders, body, localization)))));
        if (tokens != null && !isNullOrEmpty(tokens.streamingDataPoToken)
                && response.has(STREAMING_DATA)) {
            response.getObject(STREAMING_DATA).put(STREAMING_PO_TOKEN,
                    tokens.streamingDataPoToken);
        }
        return response;
    }

    @Nullable
    private static PoTokenResult getAccountPoToken(@Nonnull final JsonObject config,
                                                   @Nonnull final YoutubeAccountSession session,
                                                   @Nonnull final String videoId)
            throws InterruptedIOException {
        final PoTokenProvider provider = poTokenProvider;
        if (provider == null) {
            return null;
        }
        boolean contentBound = false;
        final JsonObject configs = config.getObject("WEB_PLAYER_CONTEXT_CONFIGS");
        if (configs != null) {
            for (final Object value : configs.values()) {
                if (value instanceof JsonObject) {
                    final String flags = ((JsonObject) value)
                            .getString("serializedExperimentFlags", "");
                    contentBound |= "true".equals(Parser.compatParseMap(flags)
                            .get("html5_generate_content_po_token"));
                }
            }
        }
        final String identifier = contentBound ? videoId : session.userSessionId();
        if (isNullOrEmpty(identifier)) {
            YoutubeDiagnostics.log(() -> "WEB_CREATOR: media proof unavailable; "
                    + "the account page has no session identifier");
            return null;
        }
        try {
            final PoTokenResult result = provider.getWebClientPoToken(videoId,
                    session.visitorData(), identifier);
            // Never replace signed-in visitor data with an anonymous provider's visitor data.
            if (result != null && session.visitorData().equals(result.visitorData)) {
                YoutubeDiagnostics.log(() -> "WEB_CREATOR: media proof "
                        + (isNullOrEmpty(result.streamingDataPoToken) ? "missing" : "available"));
                return result;
            }
        } catch (final RuntimeException e) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("Playback proof generation was interrupted");
            }
            // WebView may be missing or fail. Keep the existing Studio fallback usable.
            YoutubeDiagnostics.log(() -> "WEB_CREATOR: media proof provider failed ("
                    + e.getClass().getSimpleName() + ")");
        }
        return null;
    }

    /**
     * Removes the formats which have no address, which YouTube only serves by the protocol which
     * the extractor does not have (SABR). The clients which take an account have such formats
     * next to those which can be used.
     */
    private static void removeFormatsWithoutAnAddress(@Nonnull final JsonObject streamingData) {
        for (final String key : new String[]{FORMATS, ADAPTIVE_FORMATS}) {
            final JsonArray formats = streamingData.getArray(key);
            if (formats != null) {
                formats.removeIf(format -> !(format instanceof JsonObject)
                        || !(((JsonObject) format).has("url")
                        || ((JsonObject) format).has("signatureCipher")
                        || ((JsonObject) format).has("cipher")));
            }
        }
    }

    /**
     * Describes what the page of a video said to the account in a line, without anything which
     * identifies the account.
     */
    @Nonnull
    private static String describe(@Nonnull final YoutubeAccountSession session) {
        final JsonObject playability = session.playerResponse() != null
                ? session.playerResponse().getObject(PLAYABILITY_STATUS) : null;
        return "The page of the video says "
                + (playability != null ? playability.getString("status", "nothing") : "nothing")
                + (playability != null && playability.has("reason")
                ? " (" + playability.getString("reason") + ")" : "")
                + " to the account; signed in: " + session.loggedIn()
                + ", session of the user: " + (session.userSessionId() != null)
                + ", brand account: " + (session.delegatedSessionId() != null)
                + ", session index: " + session.sessionIndex()
                + ", cookies of the visitor: " + session.browserCookies().keySet();
    }

    @Nonnull
    static PlayerResult getPlayerResponse(@Nonnull final List<YoutubePlayerClient> clients,
                                          @Nonnull final YoutubePlayerClientHealth health,
                                          @Nonnull final ContentCountry contentCountry,
                                          @Nonnull final Localization localization,
                                          @Nonnull final String videoId)
            throws IOException, ExtractionException {
        PlayerResult firstResult = null;
        final List<YoutubePlayerClient> failedClients = new ArrayList<>();
        final long deadline = System.currentTimeMillis() + CLIENT_CHAIN_BUDGET_MS;

        for (final YoutubePlayerClient client : health.order(clients)) {
            if (firstResult != null && System.currentTimeMillis() > deadline) {
                YoutubeDiagnostics.log(() -> "Player request budget of " + CLIENT_CHAIN_BUDGET_MS
                        + " ms spent, " + (clients.size() - failedClients.size())
                        + " clients left untried");
                break;
            }
            // A nonce must be different for each client
            final String cpn = generateContentPlaybackNonce();
            final ClientResponse clientResponse;
            if (client == YoutubePlayerClient.WEB_EMBEDDED) {
                if (!canUseWebEmbedded()) {
                    YoutubeDiagnostics.log(() -> "WEB_EMBEDDED: skipped (JavaScript runtime "
                            + "unavailable)");
                    if (firstResult == null) {
                        firstResult = new PlayerResult(client, new JsonObject(), cpn,
                                new ExtractionException("WEB_EMBEDDED client unavailable"));
                    }
                    failedClients.add(client);
                    continue;
                }
                try {
                    clientResponse = requestWebEmbeddedPlayerResponse(contentCountry,
                            localization, videoId, cpn);
                } catch (final InterruptedIOException e) {
                    throw e;
                } catch (final ReCaptchaException e) {
                    YoutubeDiagnostics.log(() -> "WEB_EMBEDDED: rate-limited (HTTP 429)");
                    if (firstResult == null) {
                        firstResult = new PlayerResult(client, new JsonObject(), cpn, e);
                    }
                    failedClients.add(client);
                    continue;
                } catch (final IOException | ExtractionException e) {
                    if (firstResult == null) {
                        throw e;
                    }
                    YoutubeDiagnostics.log(() -> "WEB_EMBEDDED: request failed ("
                            + e.getClass().getSimpleName() + ")");
                    failedClients.add(client);
                    continue;
                }
                if (clientResponse == null) {
                    if (firstResult == null) {
                        firstResult = new PlayerResult(client, new JsonObject(), cpn,
                                new ExtractionException(
                                        "WEB_EMBEDDED signature timestamp unavailable"));
                    }
                    failedClients.add(client);
                    continue;
                }
            } else if (client == YoutubePlayerClient.WEB) {
                if (!canUseAnonymousWeb()) {
                    YoutubeDiagnostics.log(() -> "WEB: skipped (proof of origin or JavaScript "
                            + "runtime unavailable)");
                    if (firstResult == null) {
                        firstResult = new PlayerResult(client, new JsonObject(), cpn,
                                new ExtractionException("WEB client unavailable"));
                    }
                    failedClients.add(client);
                    continue;
                }
                try {
                    clientResponse = requestAnonymousWebPlayerResponse(contentCountry,
                            localization, videoId, cpn);
                } catch (final InterruptedIOException e) {
                    throw e;
                } catch (final ReCaptchaException e) {
                    YoutubeDiagnostics.log(() -> "WEB: rate-limited (HTTP 429)");
                    if (firstResult == null) {
                        firstResult = new PlayerResult(client, new JsonObject(), cpn, e);
                    }
                    failedClients.add(client);
                    continue;
                } catch (final IOException | ExtractionException e) {
                    if (firstResult == null) {
                        throw e;
                    }
                    YoutubeDiagnostics.log(() -> "WEB: request failed ("
                            + e.getClass().getSimpleName() + ")");
                    failedClients.add(client);
                    continue;
                }
                if (clientResponse == null) {
                    if (firstResult == null) {
                        firstResult = new PlayerResult(client, new JsonObject(), cpn,
                                new ExtractionException(
                                        "WEB client proof of origin is unavailable"));
                    }
                    failedClients.add(client);
                    continue;
                }
            } else {
                try {
                    clientResponse = requestClientResponse(client, contentCountry,
                            localization, videoId, cpn);
                } catch (final ReCaptchaException e) {
                    // A 429 on one client should fall through to the rest of the chain rather
                    // than aborting immediately with a bot challenge.
                    YoutubeDiagnostics.log(() -> client.name()
                            + ": rate-limited (HTTP 429), trying next client");
                    if (firstResult == null) {
                        firstResult = new PlayerResult(client, new JsonObject(), cpn, e);
                    }
                    failedClients.add(client);
                    continue;
                }
            }
            final JsonObject response = clientResponse.response();

            final Failure failure = findFailure(client, clientResponse.judged(), videoId);
            YoutubeDiagnostics.log(() -> describe(client, response, failure));
            if (failure == null) {
                final JsonObject streamingData = response.getObject(STREAMING_DATA);
                if (client.requiresJavaScript()) {
                    removeFormatsWithoutAnAddress(streamingData);
                    try {
                        YoutubeJavaScriptPlayerManager.prepareStreamingData(videoId, streamingData);
                    } catch (final ParsingException e) {
                        YoutubeDiagnostics.log(() -> client.name()
                                + ": the challenges of its streams could not be solved: "
                                + e.getMessage());
                        if (firstResult == null) {
                            firstResult = new PlayerResult(client, response, cpn, e);
                        }
                        failedClients.add(client);
                        continue;
                    }
                }
                if (!client.areMuxedFormatsUsable()) {
                    streamingData.remove(FORMATS);
                }
                // Revalidate after dropping unusable formats: a client which had only those
                // (e.g. ANDROID_VR muxed or WEB SABR-only) would otherwise be declared a success
                // with zero streams, stopping the chain and preventing fallbacks.
                final Failure afterFiltering = findFailure(client, response, videoId);
                if (afterFiltering == null) {
                    health.recordSuccess(client);
                    // Now that a client is known to work, the ones which failed before it are the
                    // ones which are at fault. If all fail it is more likely the video.
                    failedClients.forEach(health::recordFailure);
                    return new PlayerResult(client, response, cpn, null);
                }
                final PlayerResult filtered = new PlayerResult(client, response, cpn,
                        afterFiltering.exception());
                if (firstResult == null) {
                    firstResult = filtered;
                }
                failedClients.add(client);
                continue;
            }

            final PlayerResult result = new PlayerResult(client, response, cpn,
                    failure.exception());
            if (!failure.clientLevel()) {
                // The client did its job, the video can't be played
                health.recordSuccess(client);
                return result;
            }

            if (firstResult == null) {
                firstResult = result;
            }
            failedClients.add(client);
        }

        // The list of clients is not empty, so one of them has been tried
        return Objects.requireNonNull(firstResult);
    }

    @Nullable
    private static PoTokenResult getAnonymousWebPoToken(@Nonnull final String videoId)
            throws InterruptedIOException {
        final PoTokenProvider provider = poTokenProvider;
        if (provider == null) {
            return null;
        }
        try {
            final PoTokenResult result = provider.getWebClientPoToken(videoId);
            if (result != null
                    && !isNullOrEmpty(result.visitorData)
                    && !isNullOrEmpty(result.playerRequestPoToken)) {
                YoutubeDiagnostics.log(() -> "WEB: proof of origin available");
                return result;
            }
            YoutubeDiagnostics.log(() -> "WEB: proof of origin provider returned no token");
        } catch (final Exception e) {
            if (e instanceof InterruptedIOException) {
                throw (InterruptedIOException) e;
            }
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("Playback proof generation was interrupted");
            }
            YoutubeDiagnostics.log(() -> "WEB: proof of origin provider failed ("
                    + e.getClass().getSimpleName() + ")");
        }
        return null;
    }

    @Nullable
    private static ClientResponse requestAnonymousWebPlayerResponse(
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final Localization localization,
            @Nonnull final String videoId,
            @Nonnull final String cpn) throws IOException, ExtractionException {
        final PoTokenResult tokens = getAnonymousWebPoToken(videoId);
        if (tokens == null) {
            return null;
        }

        final InnertubeClientRequestInfo info = YoutubePlayerClient.WEB.createRequestInfo();
        try {
            info.clientInfo.clientVersion = getClientVersion();
        } catch (final InterruptedIOException e) {
            throw e;
        } catch (final IOException | ExtractionException ignored) {
            // Fall back to the profile's built-in or remote-configured client version.
        }
        info.clientInfo.visitorData = tokens.visitorData;

        final int signatureTimestamp;
        try {
            signatureTimestamp = YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId);
        } catch (final ParsingException e) {
            YoutubeDiagnostics.log(() -> "WEB: could not get signatureTimestamp: "
                    + e.getMessage());
            return null;
        }

        final JsonObject response = postAnonymousWebPlayerRequest(info, tokens,
                signatureTimestamp, contentCountry, localization, videoId, cpn);
        if (isPlayabilityStatusOk(response) || isEnglish(localization)) {
            return new ClientResponse(response, response);
        }

        try {
            final JsonObject englishResponse = postAnonymousWebPlayerRequest(info, tokens,
                    signatureTimestamp, contentCountry, Localization.DEFAULT, videoId, cpn);
            return new ClientResponse(response,
                    isPlayabilityStatusOk(englishResponse) ? response : englishResponse);
        } catch (final InterruptedIOException e) {
            throw e;
        } catch (final IOException | ExtractionException e) {
            return new ClientResponse(response, response);
        }
    }

    @Nonnull
    private static JsonObject postAnonymousWebPlayerRequest(
            @Nonnull final InnertubeClientRequestInfo info,
            @Nonnull final PoTokenResult tokens,
            final int signatureTimestamp,
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final Localization localization,
            @Nonnull final String videoId,
            @Nonnull final String cpn) throws IOException, ExtractionException {
        final JsonBuilder<JsonObject> builder = prepareJsonBuilder(localization, contentCountry,
                info, null);
        builder.object("playbackContext")
                .object("contentPlaybackContext")
                .value("signatureTimestamp", signatureTimestamp)
                .value("html5Preference", "HTML5_PREF_WANTS")
                .end()
                .end();
        builder.object("serviceIntegrityDimensions")
                .value("poToken", tokens.playerRequestPoToken)
                .end();
        addVideoIdCpnAndOkChecks(builder, videoId, cpn);

        final Map<String, List<String>> headers = new HashMap<>(getYouTubeHeaders());
        headers.put("User-Agent", List.of(YoutubePlayerClient.WEB.getUserAgent(localization)));
        headers.put("X-YouTube-Client-Name", List.of(info.clientInfo.clientId));
        headers.put("X-YouTube-Client-Version", List.of(info.clientInfo.clientVersion));
        if (YoutubeAuth.isSafeHeaderValue(tokens.visitorData)) {
            headers.put("X-Goog-Visitor-Id", List.of(tokens.visitorData));
        }

        final byte[] body = JsonWriter.string(builder.done()).getBytes(StandardCharsets.UTF_8);
        final String url = YOUTUBEI_V1_URL + PLAYER + "?" + DISABLE_PRETTY_PRINT_PARAMETER;
        final JsonObject response = YoutubeRetry.withRetry(() ->
                JsonUtils.toJsonObject(getValidJsonResponseBody(
                        YoutubeRetry.checkServerError(getDownloader().postWithContentTypeJson(
                                url, headers, body, localization)))));
        if (!isNullOrEmpty(tokens.streamingDataPoToken) && response.has(STREAMING_DATA)) {
            response.getObject(STREAMING_DATA).put(STREAMING_PO_TOKEN,
                    tokens.streamingDataPoToken);
        }
        return response;
    }

    @Nullable
    private static ClientResponse requestWebEmbeddedPlayerResponse(
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final Localization localization,
            @Nonnull final String videoId,
            @Nonnull final String cpn) throws IOException, ExtractionException {
        final InnertubeClientRequestInfo info = YoutubePlayerClient.WEB_EMBEDDED
                .createRequestInfo();

        final int signatureTimestamp;
        try {
            signatureTimestamp = YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId);
        } catch (final ParsingException e) {
            YoutubeDiagnostics.log(() -> "WEB_EMBEDDED: could not get signatureTimestamp: "
                    + e.getMessage());
            return null;
        }

        final Map<String, List<String>> visitorHeaders = getWebEmbeddedHeaders(info, localization,
                null);
        YoutubeVisitorDataCache.Lookup visitorData = getVisitorData(
                info, localization, contentCountry, visitorHeaders);
        ClientResponse clientResponse = postAndJudgeWebEmbedded(info, visitorData.value(),
                signatureTimestamp, contentCountry, localization, videoId, cpn);

        if (!visitorData.fresh() && isRejectedPlayerResponse(clientResponse.judged(), videoId)) {
            VISITOR_DATA_CACHE.invalidate(getVisitorDataKey(info, localization, contentCountry),
                    visitorData.value());
            visitorData = getVisitorData(info, localization, contentCountry, visitorHeaders);
            clientResponse = postAndJudgeWebEmbedded(info, visitorData.value(),
                    signatureTimestamp, contentCountry, localization, videoId, cpn);
        }
        return clientResponse;
    }

    @Nonnull
    private static ClientResponse postAndJudgeWebEmbedded(
            @Nonnull final InnertubeClientRequestInfo info,
            @Nonnull final String visitorData,
            final int signatureTimestamp,
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final Localization localization,
            @Nonnull final String videoId,
            @Nonnull final String cpn) throws IOException, ExtractionException {
        final JsonObject response = postWebEmbeddedPlayerRequest(info, visitorData,
                signatureTimestamp, contentCountry, localization, videoId, cpn);
        if (isPlayabilityStatusOk(response) || isEnglish(localization)) {
            return new ClientResponse(response, response);
        }

        try {
            final JsonObject englishResponse = postWebEmbeddedPlayerRequest(info, visitorData,
                    signatureTimestamp, contentCountry, Localization.DEFAULT, videoId, cpn);
            return new ClientResponse(response,
                    isPlayabilityStatusOk(englishResponse) ? response : englishResponse);
        } catch (final InterruptedIOException e) {
            throw e;
        } catch (final IOException | ExtractionException e) {
            return new ClientResponse(response, response);
        }
    }

    @Nonnull
    private static Map<String, List<String>> getWebEmbeddedHeaders(
            @Nonnull final InnertubeClientRequestInfo info,
            @Nonnull final Localization localization,
            @Nullable final String visitorData) throws ExtractionException, IOException {
        final Map<String, List<String>> headers = new HashMap<>(getYouTubeHeaders());
        headers.put("User-Agent",
                List.of(YoutubePlayerClient.WEB_EMBEDDED.getUserAgent(localization)));
        headers.put("X-YouTube-Client-Name", List.of(info.clientInfo.clientId));
        headers.put("X-YouTube-Client-Version", List.of(info.clientInfo.clientVersion));
        headers.put("Referer", List.of(ClientsConstants.WEB_EMBEDDED_EMBED_URL));
        if (YoutubeAuth.isSafeHeaderValue(visitorData)) {
            headers.put("X-Goog-Visitor-Id", List.of(visitorData));
        }
        return headers;
    }

    @Nonnull
    private static JsonObject postWebEmbeddedPlayerRequest(
            @Nonnull final InnertubeClientRequestInfo info,
            @Nonnull final String visitorData,
            final int signatureTimestamp,
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final Localization localization,
            @Nonnull final String videoId,
            @Nonnull final String cpn) throws IOException, ExtractionException {
        info.clientInfo.visitorData = visitorData;
        final JsonBuilder<JsonObject> builder = prepareJsonBuilder(localization, contentCountry,
                info, ClientsConstants.WEB_EMBEDDED_EMBED_URL);
        builder.object("playbackContext")
                .object("contentPlaybackContext")
                .value("signatureTimestamp", signatureTimestamp)
                .value("html5Preference", "HTML5_PREF_WANTS")
                .end()
                .end();
        addVideoIdCpnAndOkChecks(builder, videoId, cpn);

        final Map<String, List<String>> headers = getWebEmbeddedHeaders(info, localization,
                visitorData);
        final byte[] body = JsonWriter.string(builder.done()).getBytes(StandardCharsets.UTF_8);
        final String url = YOUTUBEI_V1_URL + PLAYER + "?" + DISABLE_PRETTY_PRINT_PARAMETER;
        return YoutubeRetry.withRetry(() ->
                JsonUtils.toJsonObject(getValidJsonResponseBody(
                        YoutubeRetry.checkServerError(getDownloader().postWithContentTypeJson(
                                url, headers, body, localization)))));
    }

    /**
     * Checks whether a {@code player} response can be used.
     *
     * @return {@code null} if it can, otherwise why it can't
     */
    @Nullable
    private static Failure findFailure(@Nonnull final YoutubePlayerClient client,
                                       @Nonnull final JsonObject response,
                                       @Nonnull final String videoId) {
        final JsonObject playabilityStatus = response.getObject(PLAYABILITY_STATUS);
        if (playabilityStatus == null) {
            return clientLevelFailure(client, "player response has no playability status");
        }
        try {
            checkPlayabilityStatus(playabilityStatus);
        } catch (final ParsingException e) {
            final String status = playabilityStatus.getString("status", "");
            // The exception of a refusal which is not specific is the plain one
            final boolean clientLevel = e instanceof SignInConfirmNotBotException
                    || (e.getClass() == ContentNotAvailableException.class
                    && CLIENT_LEVEL_STATUSES.contains(status.toUpperCase(Locale.ROOT)));
            return new Failure(e, clientLevel);
        }

        final JsonObject videoDetails = response.getObject(VIDEO_DETAILS);
        if (videoDetails == null || !videoId.equals(videoDetails.getString("videoId"))) {
            return clientLevelFailure(client, "player response is not valid");
        }

        final JsonObject streamingData = response.getObject(STREAMING_DATA);
        if (streamingData == null) {
            return clientLevelFailure(client, "player response has no streams");
        }
        final JsonArray formats = streamingData.getArray(FORMATS);
        final JsonArray adaptiveFormats = streamingData.getArray(ADAPTIVE_FORMATS);
        final boolean noFormats = formats == null || formats.isEmpty();
        final boolean noAdaptiveFormats = adaptiveFormats == null || adaptiveFormats.isEmpty();
        if (noFormats
                && noAdaptiveFormats
                && isNullOrEmpty(streamingData.getString(HLS_MANIFEST_URL))
                && isNullOrEmpty(streamingData.getString(DASH_MANIFEST_URL))) {
            return clientLevelFailure(client, "player response has no streams");
        }

        if ((client.requiresAccount() || client.requiresJavaScript())
                && !hasFormatWithAnUrl(streamingData)
                && isNullOrEmpty(streamingData.getString(HLS_MANIFEST_URL))
                && isNullOrEmpty(streamingData.getString(DASH_MANIFEST_URL))) {
            // Browser responses can contain only SABR formats without direct URLs.
            return clientLevelFailure(client, "player response has streams which have no URL");
        }

        if (videoDetails.getBoolean("isLive", false)
                && isNullOrEmpty(streamingData.getString(HLS_MANIFEST_URL))) {
            // Without a manifest, the streams of a running live stream can't be played
            return clientLevelFailure(client, "player response of a live stream has no HLS "
                    + "manifest");
        }

        return null;
    }

    /**
     * Describes the answer of a client in a line, without anything of the account.
     */
    @Nonnull
    private static String describe(@Nonnull final YoutubePlayerClient client,
                                   @Nonnull final JsonObject response,
                                   @Nullable final Failure failure) {
        final JsonObject playability = response.getObject(PLAYABILITY_STATUS);
        final JsonObject streamingData = response.getObject(STREAMING_DATA);
        final JsonArray formats = streamingData != null ? streamingData.getArray(FORMATS) : null;
        final JsonArray adaptiveFormats = streamingData != null
                ? streamingData.getArray(ADAPTIVE_FORMATS) : null;
        int withUrl = 0;
        int withCipher = 0;
        int withDrm = 0;
        if (formats != null || adaptiveFormats != null) {
            for (final JsonArray array : new JsonArray[]{formats, adaptiveFormats}) {
                if (array == null) {
                    continue;
                }
                for (int i = 0; i < array.size(); i++) {
                    final JsonObject format = array.getObject(i);
                    if (format == null) {
                        continue;
                    }
                    withUrl += format.has("url") ? 1 : 0;
                    withCipher += format.has("signatureCipher") || format.has("cipher") ? 1 : 0;
                    final JsonArray drmFamilies = format.getArray("drmFamilies");
                    withDrm += (drmFamilies == null || drmFamilies.isEmpty()) ? 0 : 1;
                }
            }
        }
        final String status = playability != null
                ? playability.getString("status", "no status") : "no status";
        final String reason = playability != null && playability.has("reason")
                ? " (" + playability.getString("reason") + ")" : "";
        final int formatsCount = formats != null ? formats.size() : 0;
        final int adaptiveCount = adaptiveFormats != null ? adaptiveFormats.size() : 0;
        return client.name() + ": " + status
                + reason
                + " [logged_in=" + getLoggedIn(response) + "]"
                + ", " + formatsCount + " formats and " + adaptiveCount
                + " adaptive ones (" + withUrl + " with a URL, " + withCipher
                + " with a cipher, " + withDrm + " with DRM)"
                + (failure == null ? ", usable"
                : ", " + (failure.clientLevel() ? "refused by the client" : "refused for the video")
                + ": " + failure.exception().getClass().getSimpleName());
    }

    /**
     * @return whether YouTube took the request as one of a signed in user, as the response says
     * it, or {@code ?} if it does not
     */
    @Nonnull
    private static String getLoggedIn(@Nonnull final JsonObject response) {
        final JsonObject responseContext = response.getObject("responseContext");
        if (responseContext == null) {
            return "?";
        }
        final JsonArray serviceTrackingParams =
                responseContext.getArray("serviceTrackingParams");
        if (serviceTrackingParams == null) {
            return "?";
        }
        return serviceTrackingParams
                .streamAsJsonObjects()
                .filter(service -> "GFEEDBACK".equals(service.getString("service")))
                .flatMap(service -> {
                    final JsonArray params = service.getArray("params");
                    return params != null ? params.streamAsJsonObjects()
                            : java.util.stream.Stream.empty();
                })
                .filter(param -> "logged_in".equals(param.getString("key")))
                .map(param -> param.getString("value", "?"))
                .findFirst()
                .orElse("?");
    }

    private static boolean hasFormatWithAnUrl(@Nonnull final JsonObject streamingData) {
        for (final String key : new String[]{FORMATS, ADAPTIVE_FORMATS}) {
            final JsonArray formats = streamingData.getArray(key);
            if (formats == null) {
                continue;
            }
            for (int i = 0; i < formats.size(); i++) {
                final JsonObject format = formats.getObject(i);
                if (format == null) {
                    continue;
                }
                if (format.has("url") || format.has("signatureCipher") || format.has("cipher")) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nonnull
    private static Failure clientLevelFailure(@Nonnull final YoutubePlayerClient client,
                                              @Nonnull final String message) {
        return new Failure(new ExtractionException(client.getClientName() + " " + message), true);
    }

    /**
     * Gets the {@code player} response of the VISIONOS client.
     *
     * @deprecated use {@link #getPlayerResponse(ContentCountry, Localization, String)}, which
     * also tries other clients
     */
    @Deprecated
    public static JsonObject getVisionOsPlayerResponse(@Nonnull final ContentCountry contentCountry,
                                                       @Nonnull final Localization localization,
                                                       @Nonnull final String videoId,
                                                       @Nonnull final String cpn)
            throws IOException, ExtractionException {
        return getPlayerResponse(YoutubePlayerClient.VISIONOS, contentCountry, localization,
                videoId, cpn);
    }

    /**
     * Gets the {@code player} response of one client, without checking it.
     */
    @Nonnull
    static JsonObject getPlayerResponse(@Nonnull final YoutubePlayerClient client,
                                        @Nonnull final ContentCountry contentCountry,
                                        @Nonnull final Localization localization,
                                        @Nonnull final String videoId,
                                        @Nonnull final String cpn)
            throws IOException, ExtractionException {
        return requestClientResponse(client, contentCountry, localization, videoId, cpn)
                .response();
    }

    /**
     * A {@code player} response, and the one which its {@code playabilityStatus} is judged by.
     *
     * <p>
     * The refusals of YouTube are worded in the language of the request and are recognized by
     * their English wording, so a refusal received in another language is also requested in
     * English. Judging by it keeps the specific errors (age restriction, bot check, geographic
     * restriction...) working in every language, while the response which is used, and whose
     * error message is shown, stays in the language of the user.
     * </p>
     *
     * @param response the response in the language of the request, which is the one to use
     * @param judged   the response to check the playability of: the same one if it is playable
     *                 or in English, otherwise the English one if it could be requested
     */
    private record ClientResponse(@Nonnull JsonObject response, @Nonnull JsonObject judged) {
    }

    @Nonnull
    private static ClientResponse requestClientResponse(
            @Nonnull final YoutubePlayerClient client,
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final Localization localization,
            @Nonnull final String videoId,
            @Nonnull final String cpn) throws IOException, ExtractionException {
        final InnertubeClientRequestInfo innertubeClientRequestInfo = client.createRequestInfo();

        final Map<String, List<String>> headers = getPlayerHeaders(client, localization);

        YoutubeVisitorDataCache.Lookup visitorData = getVisitorData(
                innertubeClientRequestInfo, localization, contentCountry, headers);
        ClientResponse clientResponse = requestAndJudge(client, innertubeClientRequestInfo,
                visitorData.value(), contentCountry, localization, videoId, cpn);

        if (!visitorData.fresh() && isRejectedPlayerResponse(clientResponse.judged(), videoId)) {
            // The cached visitorData may have expired or been flagged by YouTube, so retry once
            // with a new one. Not done for a fresh value, as a new one would not change anything.
            VISITOR_DATA_CACHE.invalidate(getVisitorDataKey(innertubeClientRequestInfo,
                    localization, contentCountry), visitorData.value());
            visitorData = getVisitorData(innertubeClientRequestInfo, localization, contentCountry,
                    headers);
            clientResponse = requestAndJudge(client, innertubeClientRequestInfo,
                    visitorData.value(), contentCountry, localization, videoId, cpn);
        }

        return clientResponse;
    }

    @Nonnull
    private static ClientResponse requestAndJudge(
            @Nonnull final YoutubePlayerClient client,
            @Nonnull final InnertubeClientRequestInfo innertubeClientRequestInfo,
            @Nonnull final String visitorData,
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final Localization localization,
            @Nonnull final String videoId,
            @Nonnull final String cpn) throws IOException, ExtractionException {
        final JsonObject response = requestPlayerResponse(innertubeClientRequestInfo,
                visitorData, contentCountry, localization, videoId, cpn,
                getPlayerHeaders(client, localization));

        if (isPlayabilityStatusOk(response) || isEnglish(localization)) {
            return new ClientResponse(response, response);
        }

        try {
            final JsonObject englishResponse = requestPlayerResponse(innertubeClientRequestInfo,
                    visitorData, contentCountry, Localization.DEFAULT, videoId, cpn,
                    getPlayerHeaders(client, Localization.DEFAULT));
            // Should YouTube have changed its mind in the meantime, the first answer stands
            return new ClientResponse(response,
                    isPlayabilityStatusOk(englishResponse) ? response : englishResponse);
        } catch (final InterruptedIOException e) {
            throw e;
        } catch (final IOException | ExtractionException e) {
            // This only makes the error more precise, and the refusal is already known
            return new ClientResponse(response, response);
        }
    }

    private static boolean isEnglish(@Nonnull final Localization localization) {
        return Localization.DEFAULT.getLanguageCode().equals(localization.getLanguageCode());
    }

    private static boolean isPlayabilityStatusOk(@Nonnull final JsonObject playerResponse) {
        final String status = playerResponse.getObject(PLAYABILITY_STATUS).getString("status");
        // A missing status is not OK: treating it as such skips the English judgment request, and
        // findFailure() would later report a client-level refusal without the precise reason.
        return status != null && status.equalsIgnoreCase("ok");
    }

    @Nonnull
    private static Map<String, List<String>> getPlayerHeaders(
            @Nonnull final YoutubePlayerClient client,
            @Nonnull final Localization localization) {
        return Map.of("User-Agent", List.of(client.getUserAgent(localization)),
                "X-Goog-Api-Format-Version", List.of("2"));
    }

    @Nonnull
    private static JsonObject requestPlayerResponse(
            @Nonnull final InnertubeClientRequestInfo innertubeClientRequestInfo,
            @Nonnull final String visitorData,
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final Localization localization,
            @Nonnull final String videoId,
            @Nonnull final String cpn,
            @Nonnull final Map<String, List<String>> headers)
            throws IOException, ExtractionException {
        innertubeClientRequestInfo.clientInfo.visitorData = visitorData;

        final JsonBuilder<JsonObject> builder = prepareJsonBuilder(localization, contentCountry,
                innertubeClientRequestInfo, null);

        addVideoIdCpnAndOkChecks(builder, videoId, cpn);

        final byte[] body = JsonWriter.string(builder.done())
                .getBytes(StandardCharsets.UTF_8);

        final String url = YOUTUBEI_V1_GAPIS_URL + PLAYER + "?" + DISABLE_PRETTY_PRINT_PARAMETER
                + "&t=" + generateTParameter() + "&id=" + videoId;

        return YoutubeRetry.withRetry(() -> JsonUtils.toJsonObject(getValidJsonResponseBody(
                YoutubeRetry.checkServerError(getDownloader().postWithContentTypeJson(
                        url, headers, body, localization)))));
    }

    /**
     * Checks whether a player response looks like YouTube refused to serve this visitor, which a
     * new {@code visitorData} can fix: a bot check, or a response about another video.
     *
     * <p>
     * Other failures, such as age restrictions, are not related to the visitor and are left to
     * the caller.
     * </p>
     */
    private static boolean isRejectedPlayerResponse(
            @Nonnull final JsonObject playerResponse,
            @Nonnull final String videoId) {
        if (!videoId.equals(playerResponse.getObject(VIDEO_DETAILS).getString("videoId"))) {
            return true;
        }

        final JsonObject playabilityStatus = playerResponse.getObject(PLAYABILITY_STATUS);
        return "LOGIN_REQUIRED".equalsIgnoreCase(playabilityStatus.getString("status"))
                && playabilityStatus.getString("reason", "").contains("a bot");
    }

    /**
     * Makes the failure of a stream extraction more specific using the WEB metadata response, if
     * it is only a generic refusal.
     *
     * <p>
     * YouTube words its refusals in many ways, and the wording of a geographic restriction is not
     * always one which {@link #checkPlayabilityStatus(JsonObject)} recognizes. What does not
     * change is that the metadata of such a video lists the countries it is available in, so a
     * refused video which is not available in the country of the content is a geographic
     * restriction.
     * </p>
     *
     * @param failure             what the extraction failed with
     * @param webMetadataResponse the response of {@link #getWebMetadataPlayerResponse}, or
     *                            {@code null} if there is none
     * @param contentCountry      the country the content was requested for
     * @return {@code failure} if it is specific already or the metadata does not tell more,
     * otherwise a {@link GeographicRestrictionException} caused by it
     */
    @Nonnull
    public static ExtractionException refineFailure(
            @Nonnull final ExtractionException failure,
            @Nullable final JsonObject webMetadataResponse,
            @Nonnull final ContentCountry contentCountry) {
        if (failure.getClass() != ContentNotAvailableException.class
                || webMetadataResponse == null) {
            return failure;
        }

        final List<String> availableCountries = webMetadataResponse.getObject("microformat")
                .getObject("playerMicroformatRenderer").getArray("availableCountries").stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .toList();
        if (availableCountries.isEmpty()
                || availableCountries.stream()
                .anyMatch(contentCountry.getCountryCode()::equalsIgnoreCase)) {
            return failure;
        }

        return new GeographicRestrictionException("This video is not available in the country "
                + contentCountry.getCountryCode() + " of the content", failure);
    }

    /**
     * Checks the {@code playabilityStatus} of a {@code player} response.
     *
     * @param playabilityStatus the {@code playabilityStatus} object of the response
     * @throws ParsingException if the content can't be played: a more specific exception when the
     *                          reason is known, otherwise a {@link ContentNotAvailableException}
     */
    public static void checkPlayabilityStatus(@Nonnull final JsonObject playabilityStatus)
            throws ParsingException {
        final String status = playabilityStatus.getString("status");
        if (status == null || status.equalsIgnoreCase("ok")) {
            return;
        }

        final String reason = playabilityStatus.getString("reason");

        if (status.equalsIgnoreCase("age_check_required")
                || status.equalsIgnoreCase("age_verification_required")) {
            throw new AgeRestrictedContentException(
                    isNullOrEmpty(reason) ? "This video is age-restricted" : reason);
        }

        if (reason != null) {
            if (status.equalsIgnoreCase("login_required")) {
                // YouTube has used both wordings, depending on the client and the date
                if (reason.contains("inappropriate for some users")
                        || reason.contains("confirm your age")) {
                    throw new AgeRestrictedContentException(
                            "This age-restricted video cannot be watched anonymously");
                }

                final JsonArray messages = playabilityStatus.getArray("messages");
                if (messages != null && messages.stream()
                        .filter(String.class::isInstance)
                        .map(String.class::cast)
                        .anyMatch(message -> !isNullOrEmpty(message)
                                && message.contains("private"))) {
                    throw new PrivateContentException("This video is private");
                }

                if (reason.contains("a bot")) {
                    throw new SignInConfirmNotBotException(
                            "YouTube probably temporarily blocked anonymous watch access with this"
                                    + " IP , got error " + status + ": \"" + reason + "\"");
                }
            }

            if (status.equalsIgnoreCase("unplayable") || status.equalsIgnoreCase("error")) {
                if (reason.contains("Music Premium")) {
                    throw new YoutubeMusicPremiumContentException();
                }

                if (reason.contains("payment")) {
                    throw new PaidContentException("This video is a paid video");
                }

                if (reason.contains("members")) {
                    throw new PaidContentException("This video is only available for members of "
                            + "the channel of this video");
                }

                if (reason.contains("country")) {
                    throw new GeographicRestrictionException(
                            "This video is not available in client's country.");
                }

                if (reason.contains("closed") || reason.contains("terminated")) {
                    throw new AccountTerminatedException(reason);
                }
            }
        }

        throw new ContentNotAvailableException("Got error " + status + ": \"" + reason + "\"");
    }

    /**
     * Gets the {@code visitorData} to use for a client, from the cache if possible.
     *
     * <p>
     * A valid one must always be passed to get valid player responses, and it needs to come from
     * YouTube.
     * </p>
     */
    @Nonnull
    private static YoutubeVisitorDataCache.Lookup getVisitorData(
            @Nonnull final InnertubeClientRequestInfo innertubeClientRequestInfo,
            @Nonnull final Localization localization,
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final Map<String, List<String>> headers)
            throws IOException, ExtractionException {
        return VISITOR_DATA_CACHE.get(
                getVisitorDataKey(innertubeClientRequestInfo, localization, contentCountry),
                () -> {
                    // The request must not carry the value which is being replaced
                    innertubeClientRequestInfo.clientInfo.visitorData = null;
                    return YoutubeParsingHelper.getVisitorDataFromInnertube(
                            innertubeClientRequestInfo, localization, contentCountry, headers,
                            YOUTUBEI_V1_URL, null, false);
                });
    }

    @Nonnull
    private static String getVisitorDataKey(
            @Nonnull final InnertubeClientRequestInfo innertubeClientRequestInfo,
            @Nonnull final Localization localization,
            @Nonnull final ContentCountry contentCountry) {
        return innertubeClientRequestInfo.clientInfo.clientName + '|'
                + localization.getLocalizationCode() + '|' + contentCountry.getCountryCode();
    }

    private static void addVideoIdCpnAndOkChecks(@Nonnull final JsonBuilder<JsonObject> builder,
                                                 @Nonnull final String videoId,
                                                 @Nullable final String cpn) {
        builder.value(VIDEO_ID, videoId);

        if (cpn != null) {
            builder.value(CPN, cpn);
        }

        builder.value(CONTENT_CHECK_OK, true)
                .value(RACY_CHECK_OK, true);
    }
}
