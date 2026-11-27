package io.github.carlsum.ratelimiter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class RateLimitTest {

    @Test
    void burstDefaultsToThePermitsPerPeriod() {
        assertThat(RateLimit.perMinute(60).burst()).isEqualTo(60);
        assertThat(RateLimit.perMinute(60).withBurst(5).burst()).isEqualTo(5);
    }

    @Test
    void rejectsNonPositiveValues() {
        assertThatThrownBy(() -> RateLimit.perSecond(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RateLimit.of(1, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RateLimit.of(1, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RateLimit.perSecond(1).withBurst(0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsRatesFasterThanOnePermitPerNanosecond() {
        assertThatThrownBy(() -> RateLimit.of(2, Duration.ofNanos(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("too high");
    }

    @Test
    void rejectsBurstsThatCouldOverflowTimeArithmetic() {
        assertThatThrownBy(() -> RateLimit.perSecond(1).withBurst(Long.MAX_VALUE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("too large");
    }
}
