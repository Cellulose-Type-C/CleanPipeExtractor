package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.schabi.newpipe.extractor.exceptions.ParsingException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;

/**
 * Runs the real program of the solver on a real player of YouTube (version 1b3be681 of October
 * 2026, kept in the test resources), with Node.js. The expected answers were produced with the
 * program of yt-dlp, and they are what any engine must give, so it also checks that what is
 * bundled works. Skipped where Node.js is not installed.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class YoutubeChallengeSolverRealPlayerTest {

    private static final String PLAYER_ID = "1b3be681";

    private static final Map<String, String> N_ANSWERS = Map.of(
            "abcdefghijklmnopqrstuvwxyz0123", "v8UA6lMsoJjEFpQwgCns9c4KnVr",
            "ZyXwVuTsRqPoNmLkJiHgFe", "ZGCjSLNL7daZOFFAJCt",
            "0123456789abcdefghij", "iNQMDpSS4RqryLz2-");

    /** Where each character of the unscrambled signature comes from, for a length. */
    private static final Map<Integer, int[]> SIGNATURE_PERMUTATIONS = Map.of(
            100, new int[]{85, 98, 97, 96, 95, 94, 93, 92, 91, 90, 89, 88, 87, 86, 99, 84, 83, 82,
                    81, 80, 79, 78, 77, 76, 75, 74, 73, 72, 71, 70, 69, 68, 67, 66, 65, 64, 63,
                    62, 61, 60, 59, 58, 57, 56, 55, 54, 53, 52, 51, 50, 49, 48, 3, 46, 45, 44,
                    43, 42, 41, 40, 39, 38, 37, 36, 35, 34, 33, 32, 31, 30, 29, 28, 27, 26, 25,
                    24, 23, 22, 21, 20, 19, 18, 17, 16, 15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4},
            111, new int[]{96, 109, 108, 107, 106, 105, 104, 103, 102, 101, 100, 99, 98, 97, 110,
                    95, 94, 93, 92, 91, 90, 89, 88, 87, 86, 85, 84, 83, 82, 81, 80, 79, 78, 77,
                    76, 75, 74, 73, 72, 71, 70, 69, 68, 67, 66, 65, 64, 63, 62, 61, 60, 59, 58,
                    57, 56, 55, 54, 53, 52, 51, 50, 49, 48, 3, 46, 45, 44, 43, 42, 41, 40, 39,
                    38, 37, 36, 35, 34, 33, 32, 31, 30, 29, 28, 27, 26, 25, 24, 23, 22, 21, 20,
                    19, 18, 17, 16, 15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4});

    private String playerCode;
    private final List<String> programTypes = new ArrayList<>();
    private int downloads;
    private final Map<String, String> store = new ConcurrentHashMap<>();

    @BeforeAll
    void loadPlayer() throws IOException {
        assumeTrue(NodeJavaScriptRuntime.isAvailable(), "Node.js is not installed");
        try (InputStream stream = YoutubeChallengeSolverRealPlayerTest.class
                .getResourceAsStream("/youtube/players/" + PLAYER_ID + "-ias.js.gz")) {
            assertNotNull(stream);
            playerCode = new String(new GZIPInputStream(stream).readAllBytes(),
                    StandardCharsets.UTF_8);
        }
    }

    @BeforeEach
    void resetCounters() {
        programTypes.clear();
        downloads = 0;
        store.clear();
    }

    private YoutubeChallengeSolver newSolver() {
        final YoutubeChallengeSolver solver = new YoutubeChallengeSolver(
                new YoutubeChallengeSolver.PlayerSource() {
                    @Override
                    public YoutubeChallengeSolver.Player findCurrent(final String videoId) {
                        return new YoutubeChallengeSolver.Player(PLAYER_ID, "https://x/" + PLAYER_ID);
                    }

                    @Override
                    public String download(final YoutubeChallengeSolver.Player player) {
                        downloads++;
                        return playerCode;
                    }
                }, System::nanoTime);
        final NodeJavaScriptRuntime node = new NodeJavaScriptRuntime();
        solver.setRuntime(program -> {
            programTypes.add(program.contains("\"type\":\"preprocessed\"") ? "preprocessed"
                    : "player");
            return node.evaluate(program);
        });
        solver.setStore(new YoutubePreprocessedPlayerStore() {
            @Override
            public String load(final String playerId) {
                return store.get(playerId);
            }

            @Override
            public void save(final String playerId, final String preprocessedPlayer) {
                store.put(playerId, preprocessedPlayer);
            }
        });
        return solver;
    }

    @Test
    void nChallengesGiveTheAnswersOfYtDlp() throws Exception {
        final YoutubeChallengeSolver solver = newSolver();

        solver.prepare("v", N_ANSWERS.keySet(), List.of());

        for (final Map.Entry<String, String> answer : N_ANSWERS.entrySet()) {
            assertEquals(answer.getValue(), solver.solveN("v", answer.getKey()));
        }
    }

    @Test
    void signaturesAreUnscrambledLikeYtDlpDoes() throws Exception {
        final YoutubeChallengeSolver solver = newSolver();

        for (final Map.Entry<Integer, int[]> expected : SIGNATURE_PERMUTATIONS.entrySet()) {
            final int length = expected.getKey();
            // A signature of which each character says where it was
            final String signature = YoutubeChallengeSolver.signatureProbe(length);

            final String result = solver.solveSignature("v", signature);

            assertEquals(expected.getValue().length, result.length(), "length " + length);
            for (int i = 0; i < result.length(); i++) {
                assertEquals(expected.getValue()[i], result.charAt(i), "length " + length
                        + ", position " + i);
            }
        }
    }

    @Test
    void realSignatureLengthsAreSolvedTogetherWithN() throws Exception {
        final YoutubeChallengeSolver solver = newSolver();

        solver.prepare("v", List.of("abcdefghijklmnopqrstuvwxyz0123"), List.of(100, 111));

        assertEquals(1, programTypes.size());
        assertEquals("v8UA6lMsoJjEFpQwgCns9c4KnVr",
                solver.solveN("v", "abcdefghijklmnopqrstuvwxyz0123"));
        assertEquals(107, solver.solveSignature("v",
                YoutubeChallengeSolver.signatureProbe(111)).length());
        assertEquals(1, programTypes.size());
    }

    @Test
    void secondRunUsesWhatWasMadeFromThePlayerAndGivesTheSameAnswers() throws Exception {
        final YoutubeChallengeSolver first = newSolver();
        first.solveN("v", "abcdefghijklmnopqrstuvwxyz0123");
        assertTrue(store.containsKey(PLAYER_ID));
        final int downloadsBefore = downloads;

        // Another start of the application, which finds what was kept
        final YoutubeChallengeSolver restarted = newSolver();
        final String answer = restarted.solveN("v", "ZyXwVuTsRqPoNmLkJiHgFe");

        assertEquals("ZGCjSLNL7daZOFFAJCt", answer);
        assertEquals(downloadsBefore, downloads);
        assertEquals("preprocessed", programTypes.get(programTypes.size() - 1));
    }

    @Test
    void thingWhichIsNotAPlayerIsAFailure() {
        final YoutubeChallengeSolver solver = new YoutubeChallengeSolver(
                new YoutubeChallengeSolver.PlayerSource() {
                    @Override
                    public YoutubeChallengeSolver.Player findCurrent(final String videoId) {
                        return new YoutubeChallengeSolver.Player("notaplayer", "https://x/y");
                    }

                    @Override
                    public String download(final YoutubeChallengeSolver.Player player) {
                        return "var a = 1; function b() { return a; }";
                    }
                }, System::nanoTime);
        solver.setRuntime(new NodeJavaScriptRuntime());

        assertThrows(ParsingException.class,
                () -> solver.solveN("v", "abc"));
    }
}
