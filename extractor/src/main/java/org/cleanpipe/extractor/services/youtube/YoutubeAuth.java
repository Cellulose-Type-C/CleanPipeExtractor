package org.cleanpipe.extractor.services.youtube;

import com.grack.nanojson.JsonObject;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Adds the account of a {@link YoutubeAuthProvider} to the requests to the website of YouTube.
 *
 * <p>
 * The website proves a request comes from the owner of the account with the cookies of the
 * session, and with an {@code Authorization} header which is a hash of the time, one of the
 * cookies and the origin of the page, so that the cookies alone are not enough to forge it from
 * another site.
 * </p>
 */
final class YoutubeAuth {

    /** The cookies which the {@code Authorization} header is made from, with its schemes. */
    private static final Map<String, String> HASHED_COOKIES = new LinkedHashMap<>();

    static {
        HASHED_COOKIES.put("SAPISID", "SAPISIDHASH");
        HASHED_COOKIES.put("__Secure-1PAPISID", "SAPISID1PHASH");
        HASHED_COOKIES.put("__Secure-3PAPISID", "SAPISID3PHASH");
    }

    /** What a cookie is called, and what it can hold, so that no other header can be injected. */
    private static final Pattern COOKIE_NAME = Pattern.compile("[A-Za-z0-9_.-]+");
    private static final Pattern COOKIE_VALUE =
            Pattern.compile("[\\x21\\x23-\\x2B\\x2D-\\x3A\\x3C-\\x5B\\x5D-\\x7E]*");

    /** The hosts which an account is sent to, with the origin of their pages. */
    static final String YOUTUBE_ORIGIN = "https://www.youtube.com";
    static final String YOUTUBE_MUSIC_ORIGIN = "https://music.youtube.com";

    private static final long REJECTION_NOTIFICATION_INTERVAL_NANOS = 30_000_000_000L;

    /**
     * The only requests of the website which are made as the account. The others, such as the
     * comments, the channels and the playlists, do not need it, and a signed in user gets
     * answers which are laid out differently, so they stay anonymous and work as they do for
     * everybody.
     */
    private static final Set<String> ENDPOINTS_OF_THE_ACCOUNT = Set.of(
            // The results of some searches are only shown to signed in users
            "search",
            "account/account_menu");

    @Nullable
    private static volatile YoutubeAuthProvider provider;
    private static volatile LongSupplier nanoClock = System::nanoTime;
    private static volatile LongSupplier epochSecondsClock =
            () -> System.currentTimeMillis() / 1000;
    // Sentinel meaning "never notified", so the first rejection always notifies, regardless of
    // how long the process has been running (0 would look like "30s ago" once nanoTime passes it).
    private static final long REJECTION_NOT_NOTIFIED = Long.MIN_VALUE;
    private static final AtomicLong LAST_REJECTION_NOTIFICATION_NANOS =
            new AtomicLong(REJECTION_NOT_NOTIFIED);

    private YoutubeAuth() {
    }

    /**
     * @param endpoint the endpoint of the InnerTube API of the website, such as {@code search}
     * @return whether a request to it is made as the signed in user
     */
    static boolean sendsAccountTo(@Nonnull final String endpoint) {
        if ("search".equals(endpoint) && YoutubeCountryConfig.isAnonymousCountrySearch()) {
            return false;
        }
        return ENDPOINTS_OF_THE_ACCOUNT.contains(endpoint);
    }

    static void setProvider(@Nullable final YoutubeAuthProvider newProvider) {
        provider = newProvider;
    }

    /** For tests, which control the time. */
    static void setClocks(@Nonnull final LongSupplier newNanoClock,
                          @Nonnull final LongSupplier newEpochSecondsClock) {
        nanoClock = newNanoClock;
        epochSecondsClock = newEpochSecondsClock;
    }

    static void resetClocks() {
        nanoClock = System::nanoTime;
        epochSecondsClock = () -> System.currentTimeMillis() / 1000;
        LAST_REJECTION_NOTIFICATION_NANOS.set(REJECTION_NOT_NOTIFIED);
    }

    /**
     * @return the cookies of the account which can be sent, or an empty map if nobody is signed
     * in, which is also the case if the provider fails
     */
    @Nonnull
    private static Map<String, String> getValidCookies() {
        final YoutubeAuthProvider current = provider;
        if (current == null) {
            return Map.of();
        }

        final Map<String, String> cookies;
        try {
            cookies = current.getCookies();
        } catch (final RuntimeException e) {
            return Map.of();
        }
        if (cookies == null) {
            return Map.of();
        }

        final Map<String, String> valid = new LinkedHashMap<>();
        cookies.forEach((name, value) -> {
            if (name != null && value != null && COOKIE_NAME.matcher(name).matches()
                    && COOKIE_VALUE.matcher(value).matches()) {
                valid.put(name, value);
            }
        });
        // Without one of these the requests could not be signed, so it is not a session
        if (!valid.containsKey("SAPISID") && !valid.containsKey("__Secure-3PAPISID")
                && !valid.containsKey("__Secure-1PAPISID")) {
            return Map.of();
        }
        return valid;
    }

    static boolean isSignedIn() {
        return !getValidCookies().isEmpty();
    }

    /**
     * @return the brand account to act as, or {@code null} if nobody is signed in or the Google
     * account itself is used
     */
    @Nullable
    static String getOnBehalfOfUser() {
        final YoutubeAuthProvider current = provider;
        // The null check both guards a cleared provider and keeps the "nobody is signed in" case
        // from exposing a brand account. No second static read, so no cross-call NPE.
        if (current == null || getValidCookies().isEmpty()) {
            return null;
        }
        try {
            final String id = current.getOnBehalfOfUser();
            return id == null || !COOKIE_VALUE.matcher(id).matches() || id.isEmpty() ? null : id;
        } catch (final RuntimeException e) {
            return null;
        }
    }

    /**
     * Whether a server-derived value may go into a header as-is. Session ids and visitor
     * data come from page JSON; without this check a value containing CR/LF or similar
     * would be header injection in downloaders that do not validate (the app's OkHttp
     * downloader rejects such values, which would only fail the request).
     */
    static boolean isSafeHeaderValue(@Nullable final String value) {
        return value != null && COOKIE_VALUE.matcher(value).matches();
    }

    /** Whether [origin] is one of the origins account credentials may be sent to. */
    private static boolean isAccountOrigin(@Nonnull final String origin) {
        return YOUTUBE_ORIGIN.equals(origin) || YOUTUBE_MUSIC_ORIGIN.equals(origin);
    }

    /**
     * Adds the account to the headers of a request to a page of YouTube.
     *
     * @param headers the headers of the request, which are not changed
     * @param origin  the origin of the website which is requested, either
     *                {@link #YOUTUBE_ORIGIN} or {@link #YOUTUBE_MUSIC_ORIGIN}
     * @return the headers of the request with the account, or {@code headers} if nobody is signed
     * in
     */
    @Nonnull
    static Map<String, List<String>> addAccount(@Nonnull final Map<String, List<String>> headers,
                                                @Nonnull final String origin) {
        if (!isAccountOrigin(origin)) {
            // The account headers are credentials; this library enforces here, not just
            // by caller convention, that they only ever go to YouTube's own origins.
            return headers;
        }
        final Map<String, String> cookies = getValidCookies();
        if (cookies.isEmpty()) {
            return headers;
        }
        final String authorization = createAuthorization(cookies, origin,
                epochSecondsClock.getAsLong());
        if (authorization == null) {
            return headers;
        }

        // The provider may be replaced or cleared between calls; never dereference null here.
        int authUser = 0;
        String onBehalfOfUser = null;
        try {
            final YoutubeAuthProvider current = provider;
            if (current != null) {
                authUser = Math.max(0, current.getAuthUser());
            }
            onBehalfOfUser = getOnBehalfOfUser();
        } catch (final RuntimeException ignored) {
            // The account is used without these
        }

        final Map<String, List<String>> result = new HashMap<>(headers);
        result.put("Cookie", List.of(mergeCookies(headers.get("Cookie"), cookies)));
        result.put("Authorization", List.of(authorization));
        result.put("X-Goog-AuthUser", List.of(String.valueOf(authUser)));
        result.put("X-Origin", List.of(origin));
        result.put("Origin", List.of(origin));
        if (onBehalfOfUser != null) {
            result.put("X-Goog-PageId", List.of(onBehalfOfUser));
        }
        return result;
    }

    /**
     * Adds the account to the headers of a request of the {@code player}, with what the page of
     * the video said about the session of the account, so that all of the parts of the request
     * belong together. It is what the website does, and what yt-dlp does.
     *
     * @param headers the headers of the request, which are not changed
     * @param origin  the origin of the website which is requested
     * @param session what the page of the video said to the account
     * @return the headers of the request with the account, or {@code headers} if nobody is signed
     * in
     */
    @Nonnull
    static Map<String, List<String>> addAccount(@Nonnull final Map<String, List<String>> headers,
                                                @Nonnull final String origin,
                                                @Nonnull final YoutubeAccountSession session) {
        if (!isAccountOrigin(origin)) {
            return headers;
        }
        final Map<String, String> cookies = getValidCookies();
        if (cookies.isEmpty()) {
            return headers;
        }
        final String authorization = createAuthorization(cookies, origin,
                epochSecondsClock.getAsLong(), session.userSessionId());
        if (authorization == null) {
            return headers;
        }

        // The cookies of the visitor which the page gave go with its visitor data, and those of
        // the account win over them. Their values are server-controlled, so only well-formed
        // ones are forwarded into the Cookie header.
        final Map<String, String> allCookies = new LinkedHashMap<>();
        session.browserCookies().forEach((name, value) -> {
            if (isSafeHeaderValue(value)) {
                allCookies.put(name, value);
            }
        });
        allCookies.putAll(cookies);

        final Map<String, List<String>> result = new HashMap<>(headers);
        result.put("Cookie", List.of(mergeCookies(headers.get("Cookie"), allCookies)));
        result.put("Authorization", List.of(authorization));
        result.put("X-Origin", List.of(origin));
        result.put("Origin", List.of(origin));
        if (isSafeHeaderValue(session.delegatedSessionId())) {
            result.put("X-Goog-PageId", List.of(session.delegatedSessionId()));
        }
        if (session.delegatedSessionId() != null || session.sessionIndex() != null) {
            result.put("X-Goog-AuthUser", List.of(String.valueOf(
                    session.sessionIndex() != null ? session.sessionIndex() : 0)));
        }
        if (session.loggedIn()) {
            result.put("X-Youtube-Bootstrap-Logged-In", List.of("true"));
        }
        return result;
    }

    /**
     * Adds the cookies of the account to the headers of the request of a page, without the proof
     * of the account which the requests of the API have.
     *
     * @param headers the headers of the request, which are not changed
     * @return the headers with the cookies, or {@code headers} if nobody is signed in
     */
    @Nonnull
    static Map<String, List<String>> addAccountCookies(
            @Nonnull final Map<String, List<String>> headers) {
        final Map<String, String> cookies = getValidCookies();
        if (cookies.isEmpty()) {
            return headers;
        }
        final Map<String, List<String>> result = new HashMap<>(headers);
        result.put("Cookie", List.of(mergeCookies(headers.get("Cookie"), cookies)));
        return result;
    }

    /**
     * @return the value of the {@code Cookie} header of the cookies which the request had, with
     * those of the account, which win if the same one is in both
     */
    @Nonnull
    static String mergeCookies(@Nullable final List<String> existingHeaderValues,
                               @Nonnull final Map<String, String> accountCookies) {
        final Map<String, String> merged = new LinkedHashMap<>();
        if (existingHeaderValues != null) {
            for (final String header : existingHeaderValues) {
                for (final String cookie : header.split(";\\s*")) {
                    final int separator = cookie.indexOf('=');
                    if (separator > 0) {
                        merged.put(cookie.substring(0, separator), cookie.substring(separator + 1));
                    }
                }
            }
        }
        merged.putAll(accountCookies);

        final List<String> pairs = new ArrayList<>();
        merged.forEach((name, value) -> pairs.add(name + "=" + value));
        return String.join("; ", pairs);
    }

    /**
     * Creates the value of the {@code Authorization} header of a request.
     *
     * <p>
     * It has one hash for each of the cookies {@code SAPISID}, {@code __Secure-1PAPISID} and
     * {@code __Secure-3PAPISID} which exist, each being the SHA-1 of the time in seconds, the
     * cookie and the origin separated by spaces, which is how the website does it.
     * </p>
     *
     * @return the header value, or {@code null} if there is none of the cookies
     */
    @Nullable
    static String createAuthorization(@Nonnull final Map<String, String> cookies,
                                      @Nonnull final String origin,
                                      final long epochSeconds) {
        return createAuthorization(cookies, origin, epochSeconds, null);
    }

    /**
     * Creates the value of the {@code Authorization} header of a request, for the session of a
     * user if it is known.
     *
     * <p>
     * With a session, the session goes first in what is hashed, and the hash is followed by
     * {@code _u}: {@code SAPISIDHASH <time>_<sha1("<session> <time> <cookie> <origin>")>_u}.
     * </p>
     *
     * @param userSessionId the session of the user, or {@code null} for none
     * @return the header value, or {@code null} if there is none of the cookies
     */
    @Nullable
    static String createAuthorization(@Nonnull final Map<String, String> cookies,
                                      @Nonnull final String origin,
                                      final long epochSeconds,
                                      @Nullable final String userSessionId) {
        final boolean withSession = userSessionId != null && !userSessionId.isEmpty();
        final List<String> parts = new ArrayList<>();
        HASHED_COOKIES.forEach((cookieName, scheme) -> {
            final String value = cookies.get(cookieName);
            if (value != null && !value.isEmpty()) {
                final String hash = sha1Hex((withSession ? userSessionId + " " : "")
                        + epochSeconds + " " + value + " " + origin);
                parts.add(scheme + " " + epochSeconds + "_" + hash + (withSession ? "_u" : ""));
            }
        });
        return parts.isEmpty() ? null : String.join(" ", parts);
    }

    @Nonnull
    private static String sha1Hex(@Nonnull final String text) {
        try {
            final byte[] hash = MessageDigest.getInstance("SHA-1")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            final StringBuilder hex = new StringBuilder(hash.length * 2);
            for (final byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16))
                        .append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (final NoSuchAlgorithmException e) {
            // Every Java platform has it
            throw new IllegalStateException(e);
        }
    }

    /**
     * Tells the provider if YouTube answered a signed in request as if nobody was signed in.
     *
     * @param response a response of the website of YouTube, to a request which had the account
     */
    static void checkSessionIsAccepted(@Nonnull final JsonObject response) {
        final YoutubeAuthProvider current = provider;
        if (current == null || !isSignedIn()) {
            return;
        }

        final JsonObject responseContext = response.getObject("responseContext");
        if (responseContext == null) {
            return;
        }
        final JsonObject webContext = responseContext.getObject("mainAppWebResponseContext");
        if (webContext == null || !webContext.getBoolean("loggedOut", false)) {
            return;
        }

        // Many requests are made at once, and one notification is enough. A CAS from the sentinel
        // wins the first notification; a CAS within the interval only wins once it has elapsed.
        final long now = nanoClock.getAsLong();
        while (true) {
            final long last = LAST_REJECTION_NOTIFICATION_NANOS.get();
            if (last != REJECTION_NOT_NOTIFIED
                    && now - last < REJECTION_NOTIFICATION_INTERVAL_NANOS) {
                return;
            }
            if (LAST_REJECTION_NOTIFICATION_NANOS.compareAndSet(last, now)) {
                break;
            }
        }
        try {
            current.onSessionRejected();
        } catch (final RuntimeException ignored) {
            // Not the business of the extractor
        }
    }
}
