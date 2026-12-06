package com.eventflow.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class BackoffPolicyTest {

    private final BackoffPolicy noJitterLow = new BackoffPolicy(Duration.ofSeconds(2), Duration.ofSeconds(300), () -> 0.0);
    private final BackoffPolicy noJitterHigh = new BackoffPolicy(Duration.ofSeconds(2), Duration.ofSeconds(300), () -> 1.0);

    @Test
    void growsExponentiallyUpToTheUpperBound() {
        assertThat(noJitterHigh.delaySeconds(1)).isEqualTo(2);
        assertThat(noJitterHigh.delaySeconds(2)).isEqualTo(4);
        assertThat(noJitterHigh.delaySeconds(3)).isEqualTo(8);
        assertThat(noJitterHigh.delaySeconds(5)).isEqualTo(32);
    }

    @Test
    void jitterLowerBoundIsHalfTheDelay() {
        assertThat(noJitterLow.delaySeconds(1)).isEqualTo(1);
        assertThat(noJitterLow.delaySeconds(4)).isEqualTo(8);
    }

    @Test
    void isCappedAtMax() {
        assertThat(noJitterHigh.delaySeconds(20)).isEqualTo(300);
        assertThat(noJitterHigh.delaySeconds(1000)).isEqualTo(300); // no overflow on huge receive counts
    }

    @Test
    void treatsZeroOrNegativeReceiveCountAsFirstAttempt() {
        assertThat(noJitterHigh.delaySeconds(0)).isEqualTo(2);
        assertThat(noJitterHigh.delaySeconds(-5)).isEqualTo(2);
    }

    @Test
    void rejectsInvalidConfiguration() {
        assertThatThrownBy(() -> new BackoffPolicy(Duration.ofMillis(500), Duration.ofSeconds(10), () -> 0.5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BackoffPolicy(Duration.ofSeconds(10), Duration.ofSeconds(5), () -> 0.5))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
