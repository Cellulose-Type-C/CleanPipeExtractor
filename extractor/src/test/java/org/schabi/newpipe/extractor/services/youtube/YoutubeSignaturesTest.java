package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;

/**
 * The signatures and the throttling parameters are solved by the {@link YoutubeChallengeSolver},
 * see {@link YoutubeChallengeSolverRealPlayerTest}.
 */
class YoutubeSignaturesTest implements InitYoutubeTest {
    @ValueSource(strings = {
            "QzUGs1qRTEI",
            ""
    })
    @ParameterizedTest
    void testSignatureTimestampExtraction(@Nonnull final String videoId) throws Exception {
        final Integer signatureTimestamp =
                YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId);
        assertTrue(signatureTimestamp > 0, "signatureTimestamp is <= 0");
    }
}
