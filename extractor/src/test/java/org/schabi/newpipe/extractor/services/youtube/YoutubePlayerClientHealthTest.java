package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.schabi.newpipe.extractor.services.youtube.YoutubePlayerClient.ANDROID;
import static org.schabi.newpipe.extractor.services.youtube.YoutubePlayerClient.ANDROID_VR;
import static org.schabi.newpipe.extractor.services.youtube.YoutubePlayerClient.IOS;
import static org.schabi.newpipe.extractor.services.youtube.YoutubePlayerClient.VISIONOS;

class YoutubePlayerClientHealthTest {

    private static final Duration COOLDOWN = Duration.ofMinutes(10);
    private static final List<YoutubePlayerClient> CHAIN = YoutubePlayerClient.DEFAULT_CHAIN;

    private AtomicLong nanos;
    private YoutubePlayerClientHealth health;

    @BeforeEach
    void setUp() {
        nanos = new AtomicLong();
        health = new YoutubePlayerClientHealth(3, COOLDOWN, nanos::get);
    }

    @Test
    void keepsThePreferredOrderWhenNothingFailed() {
        assertEquals(CHAIN, health.order(CHAIN));
    }

    @Test
    void clientIsHealthyUntilTheThresholdIsReached() {
        health.recordFailure(VISIONOS);
        health.recordFailure(VISIONOS);

        assertEquals(CHAIN, health.order(CHAIN));
    }

    @Test
    void unhealthyClientIsMovedToTheEnd() {
        for (int i = 0; i < 3; i++) {
            health.recordFailure(VISIONOS);
        }

        assertEquals(List.of(IOS, ANDROID_VR, ANDROID, VISIONOS), health.order(CHAIN));
    }

    @Test
    void unhealthyClientsKeepTheirOrderAtTheEnd() {
        for (int i = 0; i < 3; i++) {
            health.recordFailure(IOS);
            health.recordFailure(VISIONOS);
        }

        assertEquals(List.of(ANDROID_VR, ANDROID, VISIONOS, IOS), health.order(CHAIN));
    }

    @Test
    void successInBetweenResetsTheCount() {
        health.recordFailure(VISIONOS);
        health.recordFailure(VISIONOS);
        health.recordSuccess(VISIONOS);
        health.recordFailure(VISIONOS);
        health.recordFailure(VISIONOS);

        assertEquals(CHAIN, health.order(CHAIN));
    }

    @Test
    void successMakesAnUnhealthyClientHealthyAtOnce() {
        for (int i = 0; i < 3; i++) {
            health.recordFailure(VISIONOS);
        }
        health.recordSuccess(VISIONOS);

        assertEquals(CHAIN, health.order(CHAIN));
    }

    @Test
    void clientIsTriedInItsPlaceAgainAfterTheCooldown() {
        for (int i = 0; i < 3; i++) {
            health.recordFailure(VISIONOS);
        }

        nanos.addAndGet(COOLDOWN.toNanos() - 1);
        assertEquals(IOS, health.order(CHAIN).get(0));

        nanos.addAndGet(1);
        assertEquals(CHAIN, health.order(CHAIN));
    }

    @Test
    void singleFailureAfterTheCooldownStartsANewOne() {
        for (int i = 0; i < 3; i++) {
            health.recordFailure(VISIONOS);
        }
        nanos.addAndGet(COOLDOWN.toNanos());
        assertEquals(CHAIN, health.order(CHAIN));

        health.recordFailure(VISIONOS);

        assertEquals(List.of(IOS, ANDROID_VR, ANDROID, VISIONOS), health.order(CHAIN));
    }

    @Test
    void orderOnlyContainsTheGivenClients() {
        for (int i = 0; i < 3; i++) {
            health.recordFailure(VISIONOS);
        }

        assertEquals(List.of(IOS, VISIONOS), health.order(List.of(VISIONOS, IOS)));
    }

    @Test
    void clearForgetsEverything() {
        for (int i = 0; i < 3; i++) {
            health.recordFailure(VISIONOS);
        }

        health.clear();

        assertEquals(CHAIN, health.order(CHAIN));
    }

    @Test
    void thresholdMustBePositive() {
        assertThrows(IllegalArgumentException.class,
                () -> new YoutubePlayerClientHealth(0, COOLDOWN, nanos::get));
    }
}
