package org.cleanpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Checks that {@code remote-config/youtube.json}, which is published for the applications, says
 * what the extractor has built in. When one is changed, the other must be too.
 */
class YoutubeRemoteConfigFileTest {

    private static String readFile() throws Exception {
        // Tests run in the directory of the module, but can be run from the root
        Path path = Path.of("..", "remote-config", "youtube.json");
        if (!Files.exists(path)) {
            path = Path.of("remote-config", "youtube.json");
        }
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    @BeforeEach
    @AfterEach
    void reset() {
        YoutubeRemoteConfig.reset();
    }

    @Test
    void fileIsValid() throws Exception {
        assertTrue(YoutubeRemoteConfig.parse(readFile()).getRevision() >= 1);
    }

    private static String readSignature() throws Exception {
        Path path = Path.of("..", "remote-config", "youtube.json.sig");
        if (!Files.exists(path)) {
            path = Path.of("remote-config", "youtube.json.sig");
        }
        return Files.readString(path, StandardCharsets.UTF_8).trim();
    }

    @Test
    void fileSignatureIsValid() throws Exception {
        // The published signature must match the embedded trusted key, or applications
        // will (rightly) refuse this very file.
        assertTrue(YoutubeRemoteConfig.apply(readFile(), readSignature()));
    }

    @Test
    void fileDescribesEveryClientAndTheChain() throws Exception {
        final JsonObject player = JsonParser.object().from(readFile()).getObject("player");

        assertEquals(YoutubePlayerClient.DEFAULT_CHAIN.stream()
                        .map(YoutubePlayerClient::getClientName).toList(),
                player.getArray("chain").stream().map(String.class::cast).toList());
        assertEquals(YoutubePlayerClient.DEFAULT_ACCOUNT_CHAIN.stream()
                        .map(YoutubePlayerClient::getClientName).toList(),
                player.getArray("accountChain").stream().map(String.class::cast).toList());
        for (final YoutubePlayerClient client : YoutubePlayerClient.values()) {
            final JsonObject values = player.getObject("clients")
                    .getObject(client.getClientName());
            assertFalse(values.isEmpty(), client + " is not in the file");
            assertTrue(values.has("clientVersion"), client + " has no version");
            // The clients of the website and of the televisions have no system
            assertEquals(client.getProfile().osVersion() != null, values.has("osVersion"),
                    client + " OS version");
        }
    }

    @Test
    void applyingTheFileChangesNothing() throws Exception {
        final List<YoutubeClientProfile> before = profiles();
        final List<YoutubePlayerClient> chainBefore = YoutubePlayerClient.getChain();
        final List<String> userAgentsBefore = userAgents();

        assertTrue(YoutubeRemoteConfig.apply(readFile(), readSignature()));

        assertEquals(before, profiles());
        assertEquals(chainBefore, YoutubePlayerClient.getChain());
        assertEquals(userAgentsBefore, userAgents());
    }

    private static List<YoutubeClientProfile> profiles() {
        return List.of(YoutubePlayerClient.values()).stream()
                .map(YoutubePlayerClient::getProfile).toList();
    }

    private static List<String> userAgents() {
        return List.of(YoutubePlayerClient.values()).stream()
                .map(client -> client.getUserAgent(null)).toList();
    }
}
