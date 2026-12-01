package org.cleanpipe.extractor.services.youtube;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonParserException;
import com.grack.nanojson.JsonWriter;
import org.cleanpipe.extractor.exceptions.ExtractionException;
import org.cleanpipe.extractor.exceptions.ParsingException;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Solves the challenges which YouTube hides in its JavaScript player, with the program of the
 * <a href="https://github.com/yt-dlp/ejs">yt-dlp/ejs</a> project, which is bundled with the
 * extractor and run by the {@link YoutubeJavaScriptRuntime} of the application.
 *
 * <p>
 * There are two kinds of challenge. The {@code n} parameter of a streaming URL is transformed by a
 * function of the player, and the stream is throttled or refused if it is not. The signature of
 * the streams which have a {@code signatureCipher} is scrambled by another one. The program finds
 * both functions in the code of the player by looking at its syntax tree, which is much more
 * robust than the regular expressions which the extractor used before.
 * </p>
 *
 * <p>
 * Preparing a player for the program takes a long time, but the result is the same for everybody,
 * so it is kept in a {@link YoutubePreprocessedPlayerStore} and reused, which makes the following
 * runs about ten times faster. Many challenges are solved with one run, and what is solved is
 * remembered for as long as the player is the current one.
 * </p>
 *
 * <p>
 * The signature is a permutation of the characters which only depends on the length of the
 * signature, so what is asked is how it scrambles a string of that length in which all the
 * characters are different, which gives the permutation for all signatures of that length.
 * </p>
 */
final class YoutubeChallengeSolver {

    /**
     * A version of the JavaScript player.
     *
     * @param id  what identifies the version, which is safe to use in a file name
     * @param url where it can be downloaded
     */
    record Player(@Nonnull String id, @Nonnull String url) {
    }

    /**
     * Where the player comes from, so that tests do not need YouTube.
     */
    interface PlayerSource {
        /**
         * @param videoId a video to find the player with if the usual way fails
         */
        @Nonnull
        Player findCurrent(@Nonnull String videoId) throws IOException, ExtractionException;

        @Nonnull
        String download(@Nonnull Player player) throws IOException, ExtractionException;
    }

    private static final String RESOURCE_DIRECTORY =
            "/org/cleanpipe/extractor/services/youtube/ejs/";

    /**
     * How long a player is taken for the current one before looking which one is.
     */
    private static final Duration PLAYER_TIME_TO_LIVE = Duration.ofHours(6);
    /**
     * How long to wait before looking again after failing to find the player, during which the
     * previous one is used.
     */
    private static final Duration PLAYER_LOOKUP_RETRY_DELAY = Duration.ofMinutes(5);

    /**
     * The most {@code n} challenges which are remembered for a player, as they differ for each
     * video. They are not worth keeping once so many have been solved.
     */
    private static final int MAX_REMEMBERED_N_CHALLENGES = 1000;

    private static final String ENHANCED_EXCEPTION_PREFIX = "enhanced_except_";

    /**
     * What is known about a version of the player.
     */
    private static final class PlayerState {
        private final Player player;
        /** The answers to the {@code n} challenges, by challenge. */
        private final Map<String, String> nAnswers = new ConcurrentHashMap<>();
        /** For a length, the position in the signature of each character of the result. */
        private final Map<Integer, int[]> signaturePermutations = new ConcurrentHashMap<>();
        /** Guarded by the state itself. */
        @Nullable
        private String preprocessed;

        private PlayerState(@Nonnull final Player player) {
            this.player = player;
        }
    }

    private final PlayerSource playerSource;
    private final LongSupplier nanoClock;
    private final String solverProgram;

    @Nullable
    private volatile YoutubeJavaScriptRuntime runtime;
    private volatile YoutubePreprocessedPlayerStore store = new InMemoryStore();

    private final Object lock = new Object();
    /** Guarded by {@link #lock}. */
    @Nullable
    private PlayerState state;
    /** The time from which to look for the current player again. Guarded by {@link #lock}. */
    private long lookAgainAtNanos;

    YoutubeChallengeSolver(@Nonnull final PlayerSource playerSource,
                           @Nonnull final LongSupplier nanoClock) {
        this(playerSource, nanoClock, loadSolverProgram());
    }

    YoutubeChallengeSolver(@Nonnull final PlayerSource playerSource,
                           @Nonnull final LongSupplier nanoClock,
                           @Nonnull final String solverProgram) {
        this.playerSource = Objects.requireNonNull(playerSource);
        this.nanoClock = Objects.requireNonNull(nanoClock);
        this.solverProgram = Objects.requireNonNull(solverProgram);
    }

    /**
     * The program is the library of the parser and generator, which defines {@code lib}, followed
     * by the core of the solver, which defines {@code jsc}. The program which is run is this, then
     * a call of {@code jsc}.
     */
    @Nonnull
    private static String loadSolverProgram() {
        return readResource("lib.min.js") + "\nObject.assign(globalThis, lib);\n"
                + readResource("core.min.js") + "\n";
    }

    @Nonnull
    private static String readResource(@Nonnull final String name) {
        try (InputStream stream =
                     YoutubeChallengeSolver.class.getResourceAsStream(RESOURCE_DIRECTORY + name)) {
            if (stream == null) {
                throw new IllegalStateException("Missing resource " + name);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void setRuntime(@Nullable final YoutubeJavaScriptRuntime newRuntime) {
        runtime = newRuntime;
    }

    void setStore(@Nullable final YoutubePreprocessedPlayerStore newStore) {
        store = newStore != null ? newStore : new InMemoryStore();
    }

    boolean isAvailable() {
        return runtime != null;
    }

    /**
     * Forgets the current player state if it no longer matches the canonical cached player URL.
     */
    void ensurePlayerUrl(@Nonnull final String url) {
        synchronized (lock) {
            if (state != null && !state.player.url().equals(url)) {
                state = null;
                lookAgainAtNanos = 0;
            }
        }
    }

    /**
     * Forgets the player and everything which was learnt from it.
     */
    void clear() {
        synchronized (lock) {
            state = null;
            lookAgainAtNanos = 0;
        }
    }

    // What is asked

    /**
     * Solves challenges, which is faster than solving them one at a time, as the program is run
     * once for all of them. What is already known is not asked again.
     *
     * @param videoId             a video to find the player with, if needed
     * @param nChallenges         the values of the {@code n} parameter
     * @param signatureLengths    the lengths of the signatures
     * @throws ParsingException if the program failed or can not run
     */
    void prepare(@Nonnull final String videoId,
                 @Nonnull final Collection<String> nChallenges,
                 @Nonnull final Collection<Integer> signatureLengths)
            throws IOException, ExtractionException {
        solve(videoId, nChallenges, signatureLengths);
    }

    /**
     * @return what the player makes of an {@code n} parameter
     */
    @Nonnull
    String solveN(@Nonnull final String videoId, @Nonnull final String challenge)
            throws IOException, ExtractionException {
        final PlayerState solved = solve(videoId, List.of(challenge), List.of());
        return Objects.requireNonNull(solved.nAnswers.get(challenge));
    }

    /**
     * Unscrambles a signature.
     *
     * @return the signature to send
     */
    @Nonnull
    String solveSignature(@Nonnull final String videoId, @Nonnull final String signature)
            throws IOException, ExtractionException {
        final PlayerState solved = solve(videoId, List.of(), List.of(signature.length()));
        final int[] permutation = Objects.requireNonNull(
                solved.signaturePermutations.get(signature.length()));

        final StringBuilder result = new StringBuilder(permutation.length);
        for (final int index : permutation) {
            result.append(signature.charAt(index));
        }
        return result.toString();
    }

    // The work

    @Nonnull
    private PlayerState solve(@Nonnull final String videoId,
                              @Nonnull final Collection<String> nChallenges,
                              @Nonnull final Collection<Integer> signatureLengths)
            throws IOException, ExtractionException {
        final YoutubeJavaScriptRuntime currentRuntime = runtime;
        if (currentRuntime == null) {
            throw new ParsingException("No JavaScript runtime is available");
        }

        final PlayerState current = getCurrentPlayerState(videoId);
        // One run at a time for a player, and what the ones which waited asked is often solved
        // by the one before
        synchronized (current) {
            final Set<String> missingN = new LinkedHashSet<>();
            for (final String challenge : nChallenges) {
                if (!current.nAnswers.containsKey(challenge)) {
                    missingN.add(challenge);
                }
            }
            final Set<Integer> missingLengths = new LinkedHashSet<>();
            for (final int length : signatureLengths) {
                if (length > 0 && !current.signaturePermutations.containsKey(length)) {
                    missingLengths.add(length);
                }
            }
            if (missingN.isEmpty() && missingLengths.isEmpty()) {
                return current;
            }

            if (current.nAnswers.size() + missingN.size() > MAX_REMEMBERED_N_CHALLENGES) {
                current.nAnswers.clear();
            }
            // The player may have been replaced while waiting for this state's lock; solving the
            // old player's challenges and returning them as current would be wrong. Retry against
            // the player which is current now (bounded, as identity only changes on new versions).
            if (current != getCurrentPlayerState(videoId)) {
                return solve(videoId, nChallenges, signatureLengths);
            }
            final long startedAt = System.nanoTime();
            run(currentRuntime, current, buildRequests(missingN, missingLengths));
            YoutubeDiagnostics.log(() -> "Solved " + missingN.size() + " n challenges and "
                    + missingLengths.size() + " signature lengths for the player "
                    + current.player.id() + " in "
                    + Duration.ofNanos(System.nanoTime() - startedAt).toMillis() + " ms");
            return current;
        }
    }

    @Nonnull
    private PlayerState getCurrentPlayerState(@Nonnull final String videoId)
            throws IOException, ExtractionException {
        synchronized (lock) {
            final long now = nanoClock.getAsLong();
            // The subtraction keeps working if the clock wraps around
            if (state != null && lookAgainAtNanos - now > 0) {
                return state;
            }

            final Player found;
            try {
                found = playerSource.findCurrent(videoId);
            } catch (final IOException | ExtractionException e) {
                if (state == null) {
                    throw e;
                }
                // The previous one is better than nothing, look again later
                lookAgainAtNanos = now + PLAYER_LOOKUP_RETRY_DELAY.toNanos();
                return state;
            }

            lookAgainAtNanos = now + PLAYER_TIME_TO_LIVE.toNanos();
            // A different URL for the same id is a different file (A/B rollout). Identity is the
            // URL, matching ensurePlayerUrl, otherwise the two paths fight over the same state.
            if (state == null || !state.player.url().equals(found.url())) {
                state = new PlayerState(found);
            }
            return state;
        }
    }

    /**
     * Runs the program for the requests, from the player which was prepared before if there is
     * one.
     */
    private void run(@Nonnull final YoutubeJavaScriptRuntime currentRuntime,
                     @Nonnull final PlayerState player,
                     @Nonnull final JsonArray requests)
            throws IOException, ExtractionException {
        String preprocessed = player.preprocessed;
        if (preprocessed == null) {
            try {
                preprocessed = store.load(player.player.id());
            } catch (final RuntimeException e) {
                // The store is application code; a corrupt/unreadable entry must not abort solving.
                // Treat it as a cache miss and rebuild from the raw player below.
                preprocessed = null;
            }
        }

        final boolean fromStore = preprocessed != null;
        YoutubeDiagnostics.log(() -> "Solving with the player " + player.player.id()
                + (fromStore ? " made before" : ", which has to be made first"));
        if (preprocessed != null) {
            try {
                final JsonObject result = execute(currentRuntime,
                        input("preprocessed", "preprocessed_player", preprocessed, requests,
                                false));
                player.preprocessed = preprocessed;
                applyResponses(player, requests, result);
                return;
            } catch (final ParsingException e) {
                // What was kept can be damaged, or made by an older version of the program, so
                // make it again from the player. If that fails too, it is the player.
                player.preprocessed = null;
            }
        }

        final String code = playerSource.download(player.player);
        final JsonObject result = execute(currentRuntime,
                input("player", "player", code, requests, true));
        final String produced = result.getString("preprocessed_player");
        applyResponses(player, requests, result);

        if (produced != null && !produced.isEmpty()) {
            player.preprocessed = produced;
            try {
                store.save(player.player.id(), produced);
            } catch (final RuntimeException ignored) {
                // Only means that it will be made again
            }
        }
    }

    @Nonnull
    private static JsonObject input(@Nonnull final String type,
                                    @Nonnull final String codeKey,
                                    @Nonnull final String code,
                                    @Nonnull final JsonArray requests,
                                    final boolean outputPreprocessed) {
        final JsonObject input = new JsonObject();
        input.put("type", type);
        input.put(codeKey, code);
        input.put("requests", requests);
        if (outputPreprocessed) {
            input.put("output_preprocessed", true);
        }
        return input;
    }

    @Nonnull
    private JsonObject execute(@Nonnull final YoutubeJavaScriptRuntime currentRuntime,
                               @Nonnull final JsonObject input) throws ParsingException {
        final String output;
        try {
            output = currentRuntime.evaluate(
                    solverProgram + "JSON.stringify(jsc(" + JsonWriter.string(input) + "));");
        } catch (final RuntimeException e) {
            throw new ParsingException("The JavaScript runtime failed to solve the challenges", e);
        }

        final JsonObject result;
        try {
            result = JsonParser.object().from(output);
        } catch (final JsonParserException e) {
            throw new ParsingException("The challenge solver did not return JSON", e);
        }
        if (!"result".equals(result.getString("type"))) {
            throw new ParsingException("The challenge solver failed: "
                    + result.getString("error", "no reason given"));
        }
        return result;
    }

    @Nonnull
    private static JsonArray buildRequests(@Nonnull final Set<String> nChallenges,
                                           @Nonnull final Set<Integer> signatureLengths) {
        final JsonArray requests = new JsonArray();
        if (!nChallenges.isEmpty()) {
            final JsonObject request = new JsonObject();
            request.put("type", "n");
            request.put("challenges", new JsonArray(new ArrayList<>(nChallenges)));
            requests.add(request);
        }
        if (!signatureLengths.isEmpty()) {
            final List<String> probes = new ArrayList<>();
            for (final int length : signatureLengths) {
                probes.add(signatureProbe(length));
            }
            final JsonObject request = new JsonObject();
            request.put("type", "sig");
            request.put("challenges", new JsonArray(probes));
            requests.add(request);
        }
        return requests;
    }

    /**
     * A string of the given length of which no two characters are the same, which is what shows
     * where the characters of any string of this length go.
     */
    @Nonnull
    static String signatureProbe(final int length) {
        final StringBuilder probe = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            probe.append((char) i);
        }
        return probe.toString();
    }

    private static void applyResponses(@Nonnull final PlayerState player,
                                       @Nonnull final JsonArray requests,
                                       @Nonnull final JsonObject result)
            throws ParsingException {
        final JsonArray responses = result.getArray("responses");
        if (responses.size() != requests.size()) {
            throw new ParsingException("The challenge solver answered " + responses.size()
                    + " requests of " + requests.size());
        }

        // Nothing is kept until all the answers are right, so a failure leaves nothing half done
        final Map<String, String> newNAnswers = new ConcurrentHashMap<>();
        final Map<Integer, int[]> newPermutations = new ConcurrentHashMap<>();

        for (int i = 0; i < requests.size(); i++) {
            final String type = requests.getObject(i).getString("type");
            final JsonObject response = responses.getObject(i);
            if (!"result".equals(response.getString("type"))) {
                throw new ParsingException("The challenge solver could not solve the "
                        + type + " challenges: " + response.getString("error", "no reason given"));
            }

            final JsonObject answers = response.getObject("data");
            final JsonArray challenges = requests.getObject(i).getArray("challenges");
            for (int c = 0; c < challenges.size(); c++) {
                final String challenge = challenges.getString(c);
                final String answer = answers.getString(challenge);
                if (answer == null || answer.isEmpty()) {
                    throw new ParsingException("No answer for a " + type + " challenge");
                }

                if ("n".equals(type)) {
                    // YouTube's own marker for the function failing, which is not an answer
                    if (answer.startsWith(ENHANCED_EXCEPTION_PREFIX)) {
                        throw new ParsingException("The function of the player failed on an n "
                                + "challenge");
                    }
                    newNAnswers.put(challenge, answer);
                } else {
                    newPermutations.put(challenge.length(),
                            toPermutation(answer, challenge.length()));
                }
            }
        }

        player.nAnswers.putAll(newNAnswers);
        player.signaturePermutations.putAll(newPermutations);
    }

    /**
     * @param answer the result of the function on a probe
     * @param length the length of the probe
     * @return where each character of the result comes from
     */
    @Nonnull
    private static int[] toPermutation(@Nonnull final String answer, final int length)
            throws ParsingException {
        final int[] permutation = new int[answer.length()];
        for (int i = 0; i < answer.length(); i++) {
            final int index = answer.charAt(i);
            if (index >= length) {
                throw new ParsingException("The signature function made a character which was "
                        + "not in the signature");
            }
            permutation[i] = index;
        }
        return permutation;
    }

    /**
     * Keeps the latest player in memory, until the application sets another store.
     */
    private static final class InMemoryStore implements YoutubePreprocessedPlayerStore {
        @Nullable
        private String playerId;
        @Nullable
        private String preprocessed;

        @Nullable
        @Override
        public synchronized String load(@Nonnull final String id) {
            return id.equals(playerId) ? preprocessed : null;
        }

        @Override
        public synchronized void save(@Nonnull final String id,
                                      @Nonnull final String preprocessedPlayer) {
            playerId = id;
            preprocessed = preprocessedPlayer;
        }
    }
}
