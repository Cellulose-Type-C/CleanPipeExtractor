package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.exceptions.ParsingException;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * Tests the protocol with the program of the solver, and what is remembered, with a runtime which
 * plays the role of the program. That the real one works on the real player is checked in
 * {@link YoutubeChallengeSolverRealPlayerTest}.
 */
class YoutubeChallengeSolverTest {

    private static final String PROGRAM_START = "JSON.stringify(jsc(";
    private static final String SOLVER_PROGRAM = "/* the program of the solver */\n";

    /** One call of the program. */
    private record Run(String program, JsonObject input) {
        String type() {
            return input.getString("type");
        }

        List<String> challenges(final String requestType) {
            final JsonArray requests = input.getArray("requests");
            for (int i = 0; i < requests.size(); i++) {
                if (requestType.equals(requests.getObject(i).getString("type"))) {
                    return requests.getObject(i).getArray("challenges").stream()
                            .map(String.class::cast).toList();
                }
            }
            return List.of();
        }
    }

    /** Answers like the program does, with answers which are easy to know. */
    private static final class FakeRuntime implements YoutubeJavaScriptRuntime {
        final List<Run> runs = new ArrayList<>();
        /** What a signature of the given length is made into: where its characters come from. */
        Function<Integer, int[]> permutation = length -> {
            final int[] reversed = new int[length];
            for (int i = 0; i < length; i++) {
                reversed[i] = length - 1 - i;
            }
            return reversed;
        };
        Function<String, String> nAnswer = challenge -> new StringBuilder(challenge).reverse()
                + "-solved";
        RuntimeException failure;
        String rawOutput;
        String preprocessedToReturn = "preprocessed code";
        /** Edits the response before it is returned. */
        Function<JsonObject, JsonObject> editor = Function.identity();

        @Override
        public synchronized String evaluate(final String program) {
            if (failure != null) {
                throw failure;
            }
            assertTrue(program.startsWith(SOLVER_PROGRAM), "starts with the program of the solver");
            assertTrue(program.endsWith("));"), "ends with the call");
            final int start = program.lastIndexOf(PROGRAM_START) + PROGRAM_START.length();
            final JsonObject input;
            try {
                input = JsonParser.object().from(program.substring(start, program.length() - 3));
            } catch (final Exception e) {
                throw new IllegalStateException(e);
            }
            runs.add(new Run(program, input));
            if (rawOutput != null) {
                return rawOutput;
            }

            final JsonArray responses = new JsonArray();
            final JsonArray requests = input.getArray("requests");
            for (int i = 0; i < requests.size(); i++) {
                final JsonObject request = requests.getObject(i);
                final JsonObject data = new JsonObject();
                for (final Object challenge : request.getArray("challenges")) {
                    final String text = (String) challenge;
                    if ("n".equals(request.getString("type"))) {
                        data.put(text, nAnswer.apply(text));
                    } else {
                        final StringBuilder answer = new StringBuilder();
                        for (final int index : permutation.apply(text.length())) {
                            answer.append((char) index);
                        }
                        data.put(text, answer.toString());
                    }
                }
                final JsonObject response = new JsonObject();
                response.put("type", "result");
                response.put("data", data);
                responses.add(response);
            }
            JsonObject result = new JsonObject();
            result.put("type", "result");
            result.put("responses", responses);
            if (input.getBoolean("output_preprocessed", false)) {
                result.put("preprocessed_player", preprocessedToReturn);
            }
            result = editor.apply(result);
            return JsonWriter.string(result);
        }
    }

    private static final class FakePlayers implements YoutubeChallengeSolver.PlayerSource {
        String currentId = "aaaaaaaa";
        int lookups;
        int downloads;
        IOException lookupFailure;

        @Override
        public YoutubeChallengeSolver.Player findCurrent(final String videoId) throws IOException {
            lookups++;
            if (lookupFailure != null) {
                throw lookupFailure;
            }
            return new YoutubeChallengeSolver.Player(currentId,
                    "https://www.youtube.com/s/player/" + currentId + "/base.js");
        }

        @Override
        public String download(final YoutubeChallengeSolver.Player player) {
            downloads++;
            return "the code of " + player.id() + " with \"quotes\", \\ and  ";
        }
    }

    private static final class FakeStore implements YoutubePreprocessedPlayerStore {
        final Map<String, String> saved = new ConcurrentHashMap<>();
        int loads;

        @Override
        public String load(final String playerId) {
            loads++;
            return saved.get(playerId);
        }

        @Override
        public void save(final String playerId, final String preprocessedPlayer) {
            saved.put(playerId, preprocessedPlayer);
        }
    }

    private FakeRuntime runtime;
    private FakePlayers players;
    private FakeStore store;
    private AtomicLong nanos;
    private YoutubeChallengeSolver solver;

    @BeforeEach
    void setUp() {
        runtime = new FakeRuntime();
        players = new FakePlayers();
        store = new FakeStore();
        nanos = new AtomicLong(1_000_000_000_000L);
        solver = new YoutubeChallengeSolver(players, nanos::get, SOLVER_PROGRAM);
        solver.setRuntime(runtime);
        solver.setStore(store);
    }

    // Solving

    @Test
    void nChallengeIsSolvedByTheProgram() throws Exception {
        assertEquals("cba-solved", solver.solveN("v", "abc"));
    }

    @Test
    void signatureIsUnscrambledWithThePermutation() throws Exception {
        runtime.permutation = length -> new int[]{2, 0, 1};

        assertEquals("cab", solver.solveSignature("v", "abc"));
    }

    @Test
    void permutationWhichDropsCharactersGivesAShorterSignature() throws Exception {
        runtime.permutation = length -> new int[]{4, 3, 1};

        assertEquals("edb", solver.solveSignature("v", "abcde"));
    }

    @Test
    void signatureIsAskedWithAProbeOfItsLength() throws Exception {
        solver.solveSignature("v", "abcd");

        final String probe = runtime.runs.get(0).challenges("sig").get(0);
        assertEquals(4, probe.length());
        assertEquals("\u0000\u0001\u0002\u0003", probe);
    }

    @Test
    void permutationIsTheSameForAllSignaturesOfALength() throws Exception {
        runtime.permutation = length -> new int[]{1, 0};

        assertEquals("ba", solver.solveSignature("v", "ab"));
        assertEquals("yx", solver.solveSignature("v", "xy"));

        assertEquals(1, runtime.runs.size());
    }

    // Many at once

    @Test
    void manyChallengesAreSolvedWithOneRun() throws Exception {
        solver.prepare("v", List.of("n1", "n2", "n3"), List.of(3, 5));

        assertEquals(1, runtime.runs.size());
        assertEquals(List.of("n1", "n2", "n3"), runtime.runs.get(0).challenges("n"));
        assertEquals(2, runtime.runs.get(0).challenges("sig").size());

        // And they are all known afterwards
        assertEquals("1n-solved", solver.solveN("v", "n1"));
        assertEquals("3n-solved", solver.solveN("v", "n3"));
        solver.solveSignature("v", "abcde");
        assertEquals(1, runtime.runs.size());
    }

    @Test
    void duplicateChallengesAreAskedOnce() throws Exception {
        solver.prepare("v", List.of("n1", "n1", "n1"), List.of(4, 4));

        assertEquals(List.of("n1"), runtime.runs.get(0).challenges("n"));
        assertEquals(1, runtime.runs.get(0).challenges("sig").size());
    }

    @Test
    void onlyWhatIsNotKnownIsAskedAgain() throws Exception {
        solver.prepare("v", List.of("n1"), List.of(3));

        solver.prepare("v", List.of("n1", "n2"), List.of(3, 4));

        assertEquals(2, runtime.runs.size());
        assertEquals(List.of("n2"), runtime.runs.get(1).challenges("n"));
        assertEquals(1, runtime.runs.get(1).challenges("sig").size());
    }

    @Test
    void nothingIsRunWhenEverythingIsKnown() throws Exception {
        solver.prepare("v", List.of("n1"), List.of(3));

        solver.prepare("v", List.of("n1"), List.of(3));
        solver.prepare("v", List.of(), List.of());

        assertEquals(1, runtime.runs.size());
    }

    @Test
    void emptyRequestsAreNotRun() throws Exception {
        solver.prepare("v", List.of(), List.of());
        solver.prepare("v", List.of(), List.of(0, -1));

        assertTrue(runtime.runs.isEmpty());
    }

    @Test
    void requestsOnlyHaveTheKindsWhichAreAsked() throws Exception {
        solver.prepare("v", List.of("n1"), List.of());

        assertEquals(1, runtime.runs.get(0).input().getArray("requests").size());
        assertEquals(List.of(), runtime.runs.get(0).challenges("sig"));
    }

    @Test
    void concurrentCallsForTheSameChallengeRunTheProgramOnce() throws Exception {
        final ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            final List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                results.add(executor.submit(() -> solver.solveN("v", "same")));
            }
            for (final Future<String> result : results) {
                assertEquals("emas-solved", result.get());
            }
        } finally {
            executor.shutdownNow();
        }

        assertEquals(1, runtime.runs.size());
    }

    // The player and what is made from it

    @Test
    void firstRunUsesThePlayerAndKeepsWhatIsMadeFromIt() throws Exception {
        solver.solveN("v", "n1");

        final Run run = runtime.runs.get(0);
        assertEquals("player", run.type());
        assertEquals("the code of aaaaaaaa with \"quotes\", \\ and  ",
                run.input().getString("player"));
        assertTrue(run.input().getBoolean("output_preprocessed"));
        assertEquals("preprocessed code", store.saved.get("aaaaaaaa"));
        assertEquals(1, players.downloads);
    }

    @Test
    void laterRunsUseWhatWasMade() throws Exception {
        solver.solveN("v", "n1");

        solver.solveN("v", "n2");

        final Run run = runtime.runs.get(1);
        assertEquals("preprocessed", run.type());
        assertEquals("preprocessed code", run.input().getString("preprocessed_player"));
        assertFalse(run.input().has("player"));
        assertFalse(run.input().has("output_preprocessed"));
        assertEquals(1, players.downloads);
    }

    @Test
    void whatWasStoredBeforeIsUsedWithoutDownloadingThePlayer() throws Exception {
        store.saved.put("aaaaaaaa", "kept from last time");

        solver.solveN("v", "n1");

        assertEquals("preprocessed", runtime.runs.get(0).type());
        assertEquals("kept from last time",
                runtime.runs.get(0).input().getString("preprocessed_player"));
        assertEquals(0, players.downloads);
    }

    @Test
    void whatWasStoredIsOnlyReadOnce() throws Exception {
        store.saved.put("aaaaaaaa", "kept from last time");

        solver.solveN("v", "n1");
        solver.solveN("v", "n2");
        solver.solveN("v", "n3");

        assertEquals(1, store.loads);
    }

    @Test
    void whatWasStoredForAnotherPlayerIsNotUsed() throws Exception {
        store.saved.put("bbbbbbbb", "kept for another one");

        solver.solveN("v", "n1");

        assertEquals("player", runtime.runs.get(0).type());
    }

    @Test
    void damagedStoredPlayerIsMadeAgainAndReplaced() throws Exception {
        store.saved.put("aaaaaaaa", "damaged");
        // The program fails on the damaged text, and works on the real one
        final FakeRuntime original = runtime;
        solver.setRuntime(program -> {
            if (program.contains("\"preprocessed_player\":\"damaged\"")) {
                return "{\"type\":\"error\",\"error\":\"unexpected structure\"}";
            }
            return original.evaluate(program);
        });

        assertEquals("1n-solved", solver.solveN("v", "n1"));

        assertEquals(1, players.downloads);
        assertEquals("preprocessed code", store.saved.get("aaaaaaaa"));
    }

    @Test
    void playerWhichTheProgramCanNotReadIsAFailure() {
        runtime.rawOutput = "{\"type\":\"error\",\"error\":\"unexpected structure\"}";

        final ParsingException e = assertThrows(ParsingException.class,
                () -> solver.solveN("v", "n1"));

        assertTrue(e.getMessage().contains("unexpected structure"), e.getMessage());
    }

    @Test
    void storeWhichFailsToSaveIsNotAFailure() throws Exception {
        solver.setStore(new YoutubePreprocessedPlayerStore() {
            @Override
            public String load(final String playerId) {
                return null;
            }

            @Override
            public void save(final String playerId, final String preprocessedPlayer) {
                throw new IllegalStateException("disk full");
            }
        });

        assertEquals("1n-solved", solver.solveN("v", "n1"));
    }

    @Test
    void nullStoreGoesBackToTheOneInMemory() throws Exception {
        solver.setStore(null);
        solver.solveN("v", "n1");
        solver.clear();

        solver.solveN("v", "n2");

        // The second run used what the first one made, without downloading the player again
        assertEquals("preprocessed", runtime.runs.get(1).type());
        assertEquals(1, players.downloads);
    }

    // The current player

    @Test
    void currentPlayerIsLookedForAgainAfterAWhile() throws Exception {
        solver.solveN("v", "n1");
        solver.solveN("v", "n2");
        assertEquals(1, players.lookups);

        nanos.addAndGet(Duration.ofHours(6).toNanos() + 1);
        solver.solveN("v", "n3");

        assertEquals(2, players.lookups);
    }

    @Test
    void newPlayerForgetsEverythingOfTheOldOne() throws Exception {
        solver.solveN("v", "n1");
        players.currentId = "bbbbbbbb";
        nanos.addAndGet(Duration.ofHours(7).toNanos());

        solver.solveN("v", "n1");

        // The same challenge was solved again, from the new player
        assertEquals(2, runtime.runs.size());
        assertEquals("player", runtime.runs.get(1).type());
        assertEquals("the code of bbbbbbbb with \"quotes\", \\ and  ",
                runtime.runs.get(1).input().getString("player"));
        assertNotNull(store.saved.get("bbbbbbbb"));
    }

    @Test
    void samePlayerKeepsWhatWasSolved() throws Exception {
        solver.solveN("v", "n1");
        nanos.addAndGet(Duration.ofHours(7).toNanos());

        solver.solveN("v", "n1");

        assertEquals(1, runtime.runs.size());
        assertEquals(2, players.lookups);
    }

    @Test
    void failureToLookForTheCurrentPlayerKeepsTheOldOneForNow() throws Exception {
        solver.solveN("v", "n1");
        nanos.addAndGet(Duration.ofHours(7).toNanos());
        players.lookupFailure = new IOException("offline");

        assertEquals("2n-solved", solver.solveN("v", "n2"));

        // And it is not looked for at every call
        solver.solveN("v", "n3");
        assertEquals(2, players.lookups);
        nanos.addAndGet(Duration.ofMinutes(5).toNanos() + 1);
        solver.solveN("v", "n4");
        assertEquals(3, players.lookups);
    }

    @Test
    void failureToFindAnyPlayerIsAFailure() {
        players.lookupFailure = new IOException("offline");

        assertThrows(IOException.class, () -> solver.solveN("v", "n1"));
        assertTrue(runtime.runs.isEmpty());
    }

    @Test
    void clearForgetsThePlayerAndWhatWasSolved() throws Exception {
        solver.solveN("v", "n1");

        solver.clear();
        solver.solveN("v", "n1");

        assertEquals(2, players.lookups);
        assertEquals(2, runtime.runs.size());
    }

    // Failures

    @Test
    void solvingNeedsARuntime() {
        solver.setRuntime(null);

        assertFalse(solver.isAvailable());
        assertThrows(ParsingException.class, () -> solver.solveN("v", "n1"));
        assertEquals(0, players.lookups);
    }

    @Test
    void runtimeWhichFailsIsAParsingException() {
        runtime.failure = new IllegalStateException("out of memory");

        final ParsingException e = assertThrows(ParsingException.class,
                () -> solver.solveN("v", "n1"));

        assertEquals("out of memory", e.getCause().getMessage());
    }

    @Test
    void outputWhichIsNotJsonIsAFailure() {
        runtime.rawOutput = "this is not json";

        assertThrows(ParsingException.class, () -> solver.solveN("v", "n1"));
    }

    @Test
    void answersWhichAreNotAsManyAsTheRequestsAreAFailure() {
        runtime.editor = result -> {
            result.put("responses", new JsonArray());
            return result;
        };

        assertThrows(ParsingException.class, () -> solver.solveN("v", "n1"));
    }

    @Test
    void failureOfOneRequestIsAFailureAndKeepsNothing() throws Exception {
        runtime.editor = result -> {
            final JsonObject error = new JsonObject();
            error.put("type", "error");
            error.put("error", "no function found");
            result.getArray("responses").set(1, error);
            return result;
        };

        final ParsingException e = assertThrows(ParsingException.class,
                () -> solver.prepare("v", List.of("n1"), List.of(4)));

        assertTrue(e.getMessage().contains("no function found"), e.getMessage());
        // Nothing of the n answers, which were right, was kept either
        runtime.editor = Function.identity();
        solver.solveN("v", "n1");
        assertEquals(2, runtime.runs.size());
    }

    @Test
    void emptyAnswerIsAFailure() {
        runtime.nAnswer = challenge -> "";

        assertThrows(ParsingException.class, () -> solver.solveN("v", "n1"));
    }

    @Test
    void functionOfThePlayerWhichFailedIsNotAnAnswer() {
        runtime.nAnswer = challenge -> "enhanced_except_abcdef_w8_" + challenge;

        assertThrows(ParsingException.class, () -> solver.solveN("v", "n1"));
    }

    @Test
    void permutationOutsideTheSignatureIsAFailure() {
        runtime.permutation = length -> new int[]{0, 1, length};

        assertThrows(ParsingException.class, () -> solver.solveSignature("v", "abc"));
    }

    @Test
    void failedRunIsRepeatedByTheNextCall() throws Exception {
        runtime.failure = new IllegalStateException("temporary");
        assertThrows(ParsingException.class, () -> solver.solveN("v", "n1"));

        runtime.failure = null;

        assertEquals("1n-solved", solver.solveN("v", "n1"));
    }

    @Test
    void manyChallengesOfAPlayerAreNotKeptForever() throws Exception {
        for (int i = 0; i < 1200; i++) {
            solver.solveN("v", "challenge-" + i);
        }

        // Still works, and does not run out of memory with the videos of a long session
        assertEquals("0-egnellahc-solved", solver.solveN("v", "challenge-0"));
    }

    @Test
    void probeHasAllDifferentCharacters() {
        final String probe = YoutubeChallengeSolver.signatureProbe(150);

        assertEquals(150, probe.length());
        assertEquals(150, probe.chars().distinct().count());
    }

    @Test
    void realProgramIsBundled() {
        // The default program is made of the two scripts of the resources
        final YoutubeChallengeSolver real = new YoutubeChallengeSolver(players, nanos::get);
        real.setRuntime(program -> {
            assertTrue(program.contains("var lib=function"), "has the library");
            assertTrue(program.contains("Object.assign(globalThis, lib);"), "exports the library");
            assertTrue(program.contains("var jsc=function"), "has the core");
            return "{\"type\":\"result\",\"responses\":[{\"type\":\"result\","
                    + "\"data\":{\"n1\":\"answer\"}}]}";
        });

        assertDoesNotThrowAnswer(real);
    }

    private static void assertDoesNotThrowAnswer(final YoutubeChallengeSolver real) {
        try {
            assertEquals("answer", real.solveN("v", "n1"));
        } catch (final Exception e) {
            throw new AssertionError(e);
        }
    }
}
