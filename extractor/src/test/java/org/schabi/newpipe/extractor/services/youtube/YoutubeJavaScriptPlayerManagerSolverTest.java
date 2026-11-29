package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ParsingException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What the extraction of streams uses, with the solver behind it, with a player of YouTube and a
 * runtime which are scripted.
 */
class YoutubeJavaScriptPlayerManagerSolverTest {

    private static final String PROGRAM_START = "JSON.stringify(jsc(";

    private final List<String> requestedUrls = new ArrayList<>();
    private final AtomicInteger runs = new AtomicInteger();
    private final List<JsonObject> runInputs = new ArrayList<>();

    private final YoutubeJavaScriptRuntime runtime = program -> {
        runs.incrementAndGet();
        final int start = program.lastIndexOf(PROGRAM_START) + PROGRAM_START.length();
        final JsonObject input;
        try {
            input = JsonParser.object().from(program.substring(start, program.length() - 3));
        } catch (final Exception e) {
            throw new IllegalStateException(e);
        }
        runInputs.add(input);

        final JsonArray responses = new JsonArray();
        final JsonArray requests = input.getArray("requests");
        for (int i = 0; i < requests.size(); i++) {
            final JsonObject data = new JsonObject();
            for (final Object challenge : requests.getObject(i).getArray("challenges")) {
                final String text = (String) challenge;
                if ("n".equals(requests.getObject(i).getString("type"))) {
                    data.put(text, "solved-" + text);
                } else {
                    // The signature is reversed
                    final StringBuilder answer = new StringBuilder();
                    for (int index = text.length() - 1; index >= 0; index--) {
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
        final JsonObject result = new JsonObject();
        result.put("type", "result");
        result.put("responses", responses);
        result.put("preprocessed_player", "preprocessed");
        return JsonWriter.string(result);
    };

    private final Downloader downloader = new Downloader() {
        @Override
        public Response execute(final Request request) {
            requestedUrls.add(request.url());
            final String body = request.url().contains("iframe_api")
                    ? "var a = \"https:\\/\\/www.youtube.com\\/s\\/player\\/abcd1234\\/widget.js\";"
                    : "the code of the player";
            return new Response(200, "OK", Map.of(), body, request.url());
        }
    };

    @BeforeEach
    void setUp() {
        NewPipe.init(downloader);
        YoutubeJavaScriptPlayerManager.clearAllCaches();
        YoutubeJavaScriptPlayerManager.setPreprocessedPlayerStore(null);
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(runtime);
    }

    @AfterEach
    void tearDown() {
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(null);
        YoutubeJavaScriptPlayerManager.clearAllCaches();
    }

    private static JsonObject json(final String text) {
        try {
            return JsonParser.object().from(text);
        } catch (final Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // The two calls which build a stream

    @Test
    void throttlingParameterIsReplacedByTheAnswer() throws Exception {
        final String url = YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(
                "video", "https://rr1.googlevideo.com/videoplayback?id=1&n=abc123&c=WEB&x=2");

        assertEquals("https://rr1.googlevideo.com/videoplayback?id=1&n=solved-abc123&c=WEB&x=2",
                url);
    }

    @Test
    void urlWithoutAThrottlingParameterNeedsNothing() throws Exception {
        final String url = "https://rr1.googlevideo.com/videoplayback?id=1&c=IOS";

        assertEquals(url, YoutubeJavaScriptPlayerManager
                .getUrlWithThrottlingParameterDeobfuscated("video", url));
        assertEquals(0, runs.get());
        assertTrue(requestedUrls.isEmpty());
    }

    @Test
    void signatureIsUnscrambled() throws Exception {
        assertEquals("dcba", YoutubeJavaScriptPlayerManager.deobfuscateSignature("video", "abcd"));
    }

    @Test
    void playerIsFoundByItsVersionAndDownloadedOnce() throws Exception {
        YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated("video",
                "https://x/videoplayback?n=a1");
        YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated("video",
                "https://x/videoplayback?n=a2");

        assertEquals(2, runs.get());
        assertEquals("player", runInputs.get(0).getString("type"));
        assertEquals("the code of the player", runInputs.get(0).getString("player"));
        assertEquals("preprocessed", runInputs.get(1).getString("type"));
        assertEquals(1, requestedUrls.stream().filter(u -> u.contains("base.js")).count());
        assertTrue(requestedUrls.stream().anyMatch(u -> u.contains("/s/player/abcd1234/")));
    }

    // The streams of a response

    @Test
    void challengesOfAWholeResponseAreSolvedWithOneRun() throws Exception {
        final JsonObject streamingData = json("{"
                + "\"formats\":[{\"itag\":18,\"url\":\"https://x/videoplayback?a=1&n=nAAA&c=WEB\"}],"
                + "\"adaptiveFormats\":["
                + "{\"itag\":137,\"url\":\"https://x/videoplayback?n=nAAA&c=WEB\"},"
                + "{\"itag\":140,\"url\":\"https://x/videoplayback?n=nBBB&c=WEB\"},"
                + "{\"itag\":248,\"signatureCipher\":\"s=abcdef&sp=sig&url=https%3A%2F%2Fx%2Fv"
                + "ideoplayback%3Fn%3DnCCC%26c%3DWEB\"},"
                + "{\"itag\":249,\"signatureCipher\":\"s=ghijkl&sp=sig&url=https%3A%2F%2Fx%2Fv"
                + "ideoplayback%3Fn%3DnCCC%26c%3DWEB\"},"
                + "{\"itag\":250,\"signatureCipher\":\"s=abc&sp=sig&url=https%3A%2F%2Fx%2Fv"
                + "ideoplayback%3Fc%3DWEB\"},"
                + "{\"itag\":251}"
                + "]}");

        YoutubeJavaScriptPlayerManager.prepareStreamingData("video", streamingData);

        assertEquals(1, runs.get());
        final JsonObject input = runInputs.get(0);
        final JsonObject nRequest = input.getArray("requests").getObject(0);
        assertEquals("n", nRequest.getString("type"));
        assertEquals(List.of("nAAA", "nBBB", "nCCC"), nRequest.getArray("challenges"));
        final JsonObject sigRequest = input.getArray("requests").getObject(1);
        assertEquals("sig", sigRequest.getString("type"));
        // One probe for each length, whatever the number of signatures
        assertEquals(2, sigRequest.getArray("challenges").size());

        // So that building the streams afterwards runs nothing
        assertEquals("fedcba", YoutubeJavaScriptPlayerManager.deobfuscateSignature("video",
                "abcdef"));
        assertEquals("lkjihg", YoutubeJavaScriptPlayerManager.deobfuscateSignature("video",
                "ghijkl"));
        assertEquals("https://x/videoplayback?n=solved-nBBB&c=WEB",
                YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated("video",
                        "https://x/videoplayback?n=nBBB&c=WEB"));
        assertEquals(1, runs.get());
    }

    @Test
    void responseWithoutChallengesNeedsNothing() throws Exception {
        YoutubeJavaScriptPlayerManager.prepareStreamingData("video", json("{\"adaptiveFormats\":"
                + "[{\"itag\":137,\"url\":\"https://x/videoplayback?c=IOS\"}],\"formats\":[]}"));
        YoutubeJavaScriptPlayerManager.prepareStreamingData("video", new JsonObject());

        assertEquals(0, runs.get());
        assertTrue(requestedUrls.isEmpty());
    }

    // Without a runtime

    @Test
    void withoutARuntimeThereIsNoSolver() {
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(null);

        assertFalse(YoutubeJavaScriptPlayerManager.isChallengeSolverAvailable());
        assertThrows(ParsingException.class, () -> YoutubeJavaScriptPlayerManager
                .prepareStreamingData("video", json("{\"formats\":[{\"url\":"
                        + "\"https://x/videoplayback?n=a\"}]}")));
    }

    @Test
    void withoutARuntimeOnlyTheChallengesFail() throws Exception {
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(null);
        final String url = "https://rr1.googlevideo.com/videoplayback?id=1&c=IOS";

        // What needs no challenge still works, and the player is not even requested
        assertEquals(url, YoutubeJavaScriptPlayerManager
                .getUrlWithThrottlingParameterDeobfuscated("video", url));
        assertTrue(requestedUrls.isEmpty());

        final ParsingException throttling = assertThrows(ParsingException.class,
                () -> YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(
                        "video", url + "&n=abc"));
        final ParsingException signature = assertThrows(ParsingException.class,
                () -> YoutubeJavaScriptPlayerManager.deobfuscateSignature("video", "abcd"));
        assertTrue(throttling.getMessage().contains("JavaScript runtime"));
        assertTrue(signature.getMessage().contains("JavaScript runtime"));
        assertTrue(requestedUrls.isEmpty());
    }

    @Test
    void runtimeMakesTheSolverAvailable() {
        assertTrue(YoutubeJavaScriptPlayerManager.isChallengeSolverAvailable());
    }

    @Test
    void failureOfTheRuntimeIsAParsingException() {
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(program -> {
            throw new IllegalStateException("out of memory");
        });

        assertThrows(ParsingException.class, () -> YoutubeJavaScriptPlayerManager
                .getUrlWithThrottlingParameterDeobfuscated("video", "https://x/videoplayback?n=a"));
        assertThrows(ParsingException.class,
                () -> YoutubeJavaScriptPlayerManager.deobfuscateSignature("video", "abc"));
    }

    @Test
    void preparingThePlayerSolvesSomethingToMakeIt() throws Exception {
        YoutubeJavaScriptPlayerManager.prepareCurrentPlayer();

        assertEquals(1, runs.get());
        assertEquals("player", runInputs.get(0).getString("type"));
    }

    @Test
    void serviceGivesTheRuntimeToTheManager() {
        YoutubeJavaScriptPlayerManager.setJavaScriptRuntime(null);

        new YoutubeService(0).setJavaScriptRuntime(runtime);

        assertTrue(YoutubeJavaScriptPlayerManager.isChallengeSolverAvailable());
    }

    @Test
    void signatureTimestampAndSolverShareOnePlayerWhenIframeApiRotates() throws Exception {
        final AtomicInteger iframeCalls = new AtomicInteger();
        final List<String> playerUrls = new ArrayList<>();
        NewPipe.init(new Downloader() {
            @Override
            public Response execute(final Request request) {
                if (request.url().contains("iframe_api")) {
                    final int call = iframeCalls.incrementAndGet();
                    final String id = call == 1 ? "aaaa1111" : "bbbb2222";
                    final String body = "var a = \"https:\\/\\/www.youtube.com\\/s\\/player\\/"
                            + id + "\\/widget.js\";";
                    return new Response(200, "OK", Map.of(), body, request.url());
                }
                playerUrls.add(request.url());
                final String sts = request.url().contains("aaaa1111")
                        ? "signatureTimestamp:11111"
                        : "signatureTimestamp:22222";
                return new Response(200, "OK", Map.of(), sts, request.url());
            }
        });
        YoutubeJavaScriptPlayerManager.clearAllCaches();

        assertEquals(11111, YoutubeJavaScriptPlayerManager.getSignatureTimestamp("video"));
        assertEquals("dcba", YoutubeJavaScriptPlayerManager.deobfuscateSignature("video", "abcd"));
        assertEquals(1, iframeCalls.get());
        assertEquals(1, playerUrls.size());
        assertTrue(playerUrls.get(0).contains("/s/player/aaaa1111/"));
    }
}
