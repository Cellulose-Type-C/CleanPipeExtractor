package org.cleanpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.cleanpipe.extractor.ServiceList;
import org.cleanpipe.extractor.exceptions.ParsingException;

import java.util.List;

class YoutubeRemoteConfigTest {

    @BeforeEach
    void setUp() {
        SignedRemoteConfig.installTestKey();
        YoutubeRemoteConfig.reset();
    }

    @AfterEach
    void tearDown() {
        YoutubeRemoteConfig.reset();
        SignedRemoteConfig.uninstallTestKey();
    }

    private static String document(final int revision, final String player) {
        return "{\"schemaVersion\":1,\"revision\":" + revision
                + (player == null ? "" : ",\"player\":" + player) + "}";
    }

    private static String client(final String name, final String values) {
        return "{\"clients\":{\"" + name + "\":" + values + "}}";
    }

    // What is applied

    @Test
    void nothingIsAppliedByDefault() {
        assertEquals(-1, YoutubeRemoteConfig.getAppliedRevision());
        assertEquals(YoutubePlayerClient.DEFAULT_CHAIN, YoutubePlayerClient.getChain());
    }

    @Test
    void minimalDocumentIsValidAndChangesNothing() throws Exception {
        assertTrue(SignedRemoteConfig.apply(document(0, null)));

        assertEquals(0, YoutubeRemoteConfig.getAppliedRevision());
        assertEquals(YoutubePlayerClient.DEFAULT_CHAIN, YoutubePlayerClient.getChain());
        assertEquals("20.10.4", YoutubePlayerClient.IOS.createRequestInfo().clientInfo
                .clientVersion);
    }

    @Test
    void clientVersionIsReplacedInTheRequestAndTheUserAgent() throws Exception {
        SignedRemoteConfig.apply(document(1, client("IOS",
                "{\"clientVersion\":\"21.0.1\"}")));

        assertEquals("21.0.1", YoutubePlayerClient.IOS.createRequestInfo().clientInfo
                .clientVersion);
        assertEquals("com.google.ios.youtube/21.0.1 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS "
                + "X;)", YoutubePlayerClient.IOS.getUserAgent(null));
    }

    @Test
    void otherClientsAreNotAffected() throws Exception {
        SignedRemoteConfig.apply(document(1, client("IOS", "{\"clientVersion\":\"21.0.1\"}")));

        assertEquals("1.65.10", YoutubePlayerClient.ANDROID_VR.createRequestInfo().clientInfo
                .clientVersion);
        assertEquals("20.10.38", YoutubePlayerClient.ANDROID.createRequestInfo().clientInfo
                .clientVersion);
    }

    @Test
    void deviceAndSystemAreReplacedAndBuildTheUserAgent() throws Exception {
        SignedRemoteConfig.apply(document(1, client("IOS",
                "{\"deviceModel\":\"iPhone17,1\",\"osVersion\":\"19.0.1.23A355\"}")));

        final InnertubeClientRequestInfo info = YoutubePlayerClient.IOS.createRequestInfo();
        assertEquals("iPhone17,1", info.deviceInfo.deviceModel);
        assertEquals("19.0.1.23A355", info.deviceInfo.osVersion);
        assertEquals("com.google.ios.youtube/20.10.4 (iPhone17,1; U; CPU iOS 19_0_1 like Mac OS "
                + "X;)", YoutubePlayerClient.IOS.getUserAgent(null));
    }

    @Test
    void visionOsUserAgentFollowsTheVersionToo() throws Exception {
        SignedRemoteConfig.apply(document(1, client("VISIONOS",
                "{\"clientVersion\":\"1.05\",\"osVersion\":\"26.7.1.23P1\"}")));

        assertEquals("com.google.visionos.youtube/1.05(RealityDevice17,1; U; CPU visionOS 26_7_1 "
                + "like Mac OS X; GB)", YoutubePlayerClient.VISIONOS.getUserAgent(null));
        assertEquals("com.google.visionos.youtube/1.05(RealityDevice17,1; U; CPU visionOS 26_7_1 "
                + "like Mac OS X; GB)", YoutubeParsingHelper.getVisionOsUserAgent(null));
    }

    @Test
    void androidValuesAreReplaced() throws Exception {
        SignedRemoteConfig.apply(document(1, client("ANDROID",
                "{\"clientVersion\":\"21.1.2\",\"osVersion\":\"14\",\"androidSdkVersion\":34}")));

        final InnertubeClientRequestInfo info = YoutubePlayerClient.ANDROID.createRequestInfo();
        assertEquals("21.1.2", info.clientInfo.clientVersion);
        assertEquals("14", info.deviceInfo.osVersion);
        assertEquals(34, info.deviceInfo.androidSdkVersion);
        assertEquals("com.google.android.youtube/21.1.2 (Linux; U; Android 14) gzip",
                YoutubePlayerClient.ANDROID.getUserAgent(null));
    }

    @Test
    void userAgentIsUsedAsItIs() throws Exception {
        SignedRemoteConfig.apply(document(1, client("ANDROID_VR",
                "{\"clientVersion\":\"1.70.0\",\"userAgent\":\"Custom/1.0 (Test; 1)\"}")));

        assertEquals("Custom/1.0 (Test; 1)", YoutubePlayerClient.ANDROID_VR.getUserAgent(null));
        assertEquals("1.70.0", YoutubePlayerClient.ANDROID_VR.createRequestInfo().clientInfo
                .clientVersion);
    }

    @Test
    void muxedFormatsCanBeSwitchedOnAndOff() throws Exception {
        assertFalse(YoutubePlayerClient.ANDROID_VR.areMuxedFormatsUsable());
        assertTrue(YoutubePlayerClient.IOS.areMuxedFormatsUsable());

        SignedRemoteConfig.apply(document(1, "{\"clients\":{\"ANDROID_VR\":"
                + "{\"muxedFormats\":true},\"IOS\":{\"muxedFormats\":false}}}"));

        assertTrue(YoutubePlayerClient.ANDROID_VR.areMuxedFormatsUsable());
        assertFalse(YoutubePlayerClient.IOS.areMuxedFormatsUsable());
    }

    @Test
    void nullValuesAreNotSet() throws Exception {
        SignedRemoteConfig.apply(document(1, client("IOS",
                "{\"clientVersion\":null,\"userAgent\":null}")));

        assertEquals("20.10.4", YoutubePlayerClient.IOS.createRequestInfo().clientInfo
                .clientVersion);
    }

    @Test
    void unknownFieldsAndClientsAreIgnored() throws Exception {
        SignedRemoteConfig.apply("{\"schemaVersion\":1,\"revision\":1,\"future\":{\"a\":[1]},"
                + "\"player\":{\"extra\":1,\"clients\":{\"TV\":{\"clientVersion\":\"1\"},"
                + "\"IOS\":{\"clientVersion\":\"21.0.1\",\"other\":true}}}}");

        assertEquals("21.0.1", YoutubePlayerClient.IOS.createRequestInfo().clientInfo
                .clientVersion);
    }

    // The chain

    @Test
    void chainSetsWhichClientsAreUsedAndInWhichOrder() throws Exception {
        SignedRemoteConfig.apply(document(1, "{\"chain\":[\"ANDROID\",\"IOS\"]}"));

        assertEquals(List.of(YoutubePlayerClient.ANDROID, YoutubePlayerClient.IOS),
                YoutubePlayerClient.getChain());
    }

    @Test
    void chainIgnoresUnknownNamesAndDuplicates() throws Exception {
        SignedRemoteConfig.apply(document(1,
                "{\"chain\":[\"TVHTML5\",\"IOS\",\"IOS\",\"VISIONOS\"]}"));

        assertEquals(List.of(YoutubePlayerClient.IOS, YoutubePlayerClient.VISIONOS),
                YoutubePlayerClient.getChain());
    }

    @Test
    void chainWithoutAKnownClientIsRejected() {
        assertThrows(ParsingException.class,
                () -> SignedRemoteConfig.apply(document(1, "{\"chain\":[\"TVHTML5\"]}")));
        assertThrows(ParsingException.class,
                () -> SignedRemoteConfig.apply(document(1, "{\"chain\":[]}")));
        assertEquals(-1, YoutubeRemoteConfig.getAppliedRevision());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"chain\":\"IOS\"}", "{\"chain\":[\"IOS\",1]}",
            "{\"chain\":[null]}", "{\"chain\":{}}"})
    void malformedChainIsRejected(final String player) {
        assertThrows(ParsingException.class,
                () -> SignedRemoteConfig.apply(document(1, player)));
    }

    @Test
    void documentWithoutAChainUsesTheBuiltInOne() throws Exception {
        SignedRemoteConfig.apply(document(1, client("IOS", "{}")));

        assertEquals(YoutubePlayerClient.DEFAULT_CHAIN, YoutubePlayerClient.getChain());
    }

    // Revisions

    @Test
    void newerRevisionReplacesTheOldOneCompletely() throws Exception {
        SignedRemoteConfig.apply(document(1, "{\"chain\":[\"ANDROID\"],\"clients\":"
                + "{\"IOS\":{\"clientVersion\":\"21.0.1\"}}}"));

        assertTrue(SignedRemoteConfig.apply(document(2, client("ANDROID",
                "{\"clientVersion\":\"21.1.2\"}"))));

        assertEquals(2, YoutubeRemoteConfig.getAppliedRevision());
        // Nothing of the first one is left: it is replaced, not merged
        assertEquals(YoutubePlayerClient.DEFAULT_CHAIN, YoutubePlayerClient.getChain());
        assertEquals("20.10.4", YoutubePlayerClient.IOS.createRequestInfo().clientInfo
                .clientVersion);
        assertEquals("21.1.2", YoutubePlayerClient.ANDROID.createRequestInfo().clientInfo
                .clientVersion);
    }

    @Test
    void sameOrOlderRevisionIsIgnored() throws Exception {
        SignedRemoteConfig.apply(document(5, client("IOS", "{\"clientVersion\":\"21.0.5\"}")));

        assertFalse(SignedRemoteConfig.apply(document(5, client("IOS",
                "{\"clientVersion\":\"21.0.9\"}"))));
        assertFalse(SignedRemoteConfig.apply(document(4, client("IOS",
                "{\"clientVersion\":\"21.0.4\"}"))));

        assertEquals(5, YoutubeRemoteConfig.getAppliedRevision());
        assertEquals("21.0.5", YoutubePlayerClient.IOS.createRequestInfo().clientInfo
                .clientVersion);
    }

    @Test
    void invalidDocumentChangesNothing() throws Exception {
        SignedRemoteConfig.apply(document(3, client("IOS", "{\"clientVersion\":\"21.0.3\"}")));

        assertThrows(ParsingException.class, () -> SignedRemoteConfig.apply(
                document(4, client("IOS", "{\"clientVersion\":\"not valid!\"}"))));

        assertEquals(3, YoutubeRemoteConfig.getAppliedRevision());
        assertEquals("21.0.3", YoutubePlayerClient.IOS.createRequestInfo().clientInfo
                .clientVersion);
    }

    @Test
    void resetGoesBackToTheBuiltInValues() throws Exception {
        SignedRemoteConfig.apply(document(3, "{\"chain\":[\"ANDROID\"],\"clients\":"
                + "{\"IOS\":{\"clientVersion\":\"21.0.3\"}}}"));

        YoutubeRemoteConfig.reset();

        assertEquals(-1, YoutubeRemoteConfig.getAppliedRevision());
        assertEquals(YoutubePlayerClient.DEFAULT_CHAIN, YoutubePlayerClient.getChain());
        assertEquals("20.10.4", YoutubePlayerClient.IOS.createRequestInfo().clientInfo
                .clientVersion);
        // A document of any revision can be applied again
        assertTrue(SignedRemoteConfig.apply(document(0, null)));
    }

    @Test
    void parsingDoesNotApply() throws Exception {
        final YoutubeRemoteConfig config = YoutubeRemoteConfig.parse(document(9, null));

        assertEquals(9, config.getRevision());
        assertEquals(-1, YoutubeRemoteConfig.getAppliedRevision());
    }

    @Test
    void serviceAppliesAndReportsTheRevision() throws Exception {
        assertEquals(-1, ServiceList.YouTube.getRemoteConfigRevision());

        final String document = document(6, null);
        assertTrue(ServiceList.YouTube.applyRemoteConfig(document, SignedRemoteConfig.sign(document)));

        assertEquals(6, ServiceList.YouTube.getRemoteConfigRevision());
    }

    // What is rejected

    @ParameterizedTest
    @ValueSource(strings = {"", "not json", "[]", "\"text\"", "null", "{",
            "{\"revision\":1}",
            "{\"schemaVersion\":1}",
            "{\"schemaVersion\":2,\"revision\":1}",
            "{\"schemaVersion\":0,\"revision\":1}",
            "{\"schemaVersion\":\"1\",\"revision\":1}",
            "{\"schemaVersion\":1.5,\"revision\":1}",
            "{\"schemaVersion\":1,\"revision\":-1}",
            "{\"schemaVersion\":1,\"revision\":\"1\"}",
            "{\"schemaVersion\":1,\"revision\":1.5}",
            "{\"schemaVersion\":1,\"revision\":1e20}",
            "{\"schemaVersion\":1,\"revision\":true}",
            "{\"schemaVersion\":1,\"revision\":1,\"player\":[]}",
            "{\"schemaVersion\":1,\"revision\":1,\"player\":{\"clients\":[]}}",
            "{\"schemaVersion\":1,\"revision\":1,\"player\":{\"clients\":{\"IOS\":[]}}}"})
    void invalidDocumentsAreRejected(final String json) {
        assertThrows(ParsingException.class, () -> SignedRemoteConfig.apply(json));
        assertEquals(-1, YoutubeRemoteConfig.getAppliedRevision());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"clientVersion\":\"\"}",
            "{\"clientVersion\":\" 1.0\"}",
            "{\"clientVersion\":\"1.0 \"}",
            "{\"clientVersion\":\"1.0\\r\\nX-Evil: 1\"}",
            "{\"clientVersion\":\"1.0/../\"}",
            "{\"clientVersion\":\"12345678901234567890123456789012345\"}",
            "{\"clientVersion\":1.0}",
            "{\"clientVersion\":[\"1.0\"]}",
            "{\"osVersion\":\"18 3\"}",
            "{\"osVersion\":\"\"}",
            "{\"deviceModel\":\"iPhone\\n\"}",
            "{\"deviceModel\":\"\"}",
            "{\"deviceModel\":\"<script>\"}",
            "{\"androidSdkVersion\":0}",
            "{\"androidSdkVersion\":101}",
            "{\"androidSdkVersion\":\"30\"}",
            "{\"androidSdkVersion\":30.5}",
            "{\"userAgent\":\"\"}",
            "{\"userAgent\":\"Agent\\r\\nHeader: 1\"}",
            "{\"userAgent\":\"Agent\\u0000\"}",
            "{\"userAgent\":\"Ägent\"}",
            "{\"userAgent\":42}",
            "{\"muxedFormats\":\"yes\"}",
            "{\"muxedFormats\":1}"})
    void invalidClientValuesAreRejected(final String values) {
        assertThrows(ParsingException.class, () -> SignedRemoteConfig.apply(
                document(1, client("IOS", values))));
        assertEquals(-1, YoutubeRemoteConfig.getAppliedRevision());
    }

    @Test
    void errorSaysWhatIsWrong() {
        final ParsingException e = assertThrows(ParsingException.class,
                () -> SignedRemoteConfig.apply(document(1, client("ANDROID",
                        "{\"androidSdkVersion\":500}"))));

        assertTrue(e.getMessage().contains("player.clients.ANDROID.androidSdkVersion"),
                e.getMessage());
    }

    @Test
    void userAgentOfTheLongestAllowedLengthIsAccepted() throws Exception {
        final String longest = "a".repeat(300);

        SignedRemoteConfig.apply(document(1, client("IOS",
                "{\"userAgent\":\"" + longest + "\"}")));

        assertEquals(longest, YoutubePlayerClient.IOS.getUserAgent(null));
        assertThrows(ParsingException.class, () -> SignedRemoteConfig.apply(document(2,
                client("IOS", "{\"userAgent\":\"" + longest + "a\"}"))));
    }

    @Test
    void tooBigDocumentIsRejected() {
        final String padding = "x".repeat(70 * 1024);

        assertThrows(ParsingException.class, () -> SignedRemoteConfig.apply(
                "{\"schemaVersion\":1,\"revision\":1,\"padding\":\"" + padding + "\"}"));
    }

    @Test
    void unsignedDocumentIsRejected() {
        assertThrows(ParsingException.class,
                () -> YoutubeRemoteConfig.apply(document(1, null), null));
        assertThrows(ParsingException.class,
                () -> YoutubeRemoteConfig.apply(document(1, null), ""));
        assertEquals(-1, YoutubeRemoteConfig.getAppliedRevision());
    }

    @Test
    void wronglySignedDocumentIsRejected() {
        final String document = document(1, null);
        final String signature = SignedRemoteConfig.sign(document + " ");

        assertThrows(ParsingException.class,
                () -> YoutubeRemoteConfig.apply(document, signature));
        assertEquals(-1, YoutubeRemoteConfig.getAppliedRevision());
    }

    @Test
    void revisionJumpIsRejected() throws Exception {
        SignedRemoteConfig.apply(document(1, null));

        assertThrows(ParsingException.class,
                () -> SignedRemoteConfig.apply(document(200_000, null)));
        assertEquals(1, YoutubeRemoteConfig.getAppliedRevision());
    }
}
