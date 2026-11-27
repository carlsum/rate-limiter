package io.github.carlsum.ratelimiter;

import static io.github.carlsum.ratelimiter.Concurrency.runConcurrently;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class TokenBucketRateLimiterTest {

    private final FakeTicker ticker = new FakeTicker();

    // 10 per second: one permit every 100 ms, bursts of up to 10.
    private final RateLimiter limiter = RateLimiter.tokenBucket(RateLimit.perSecond(10), ticker);

    @Test
    void allowsAFullBurstThenDenies() {
        for (int i = 0; i < 10; i++) {
            assertThat(limiter.tryAcquire().allowed()).isTrue();
        }
        assertThat(limiter.tryAcquire().allowed()).isFalse();
    }

    @Test
    void remainingCountsDown() {
        assertThat(limiter.tryAcquire().remaining()).isEqualTo(9);
        assertThat(limiter.tryAcquire(4).remaining()).isEqualTo(5);
    }

    @Test
    void retryAfterIsExactlyWhenThePermitBecomesAvailable() {
        limiter.tryAcquire(10);

        RateLimitDecision denied = limiter.tryAcquire();
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.remaining()).isZero();
        assertThat(denied.retryAfter()).isEqualTo(Duration.ofMillis(100));

        ticker.advance(Duration.ofMillis(100).minusNanos(1));
        assertThat(limiter.tryAcquire().allowed()).isFalse();
        ticker.advance(Duration.ofNanos(1));
        assertThat(limiter.tryAcquire().allowed()).isTrue();
    }

    @Test
    void refillsAtTheSustainedRate() {
        limiter.tryAcquire(10);
        ticker.advance(Duration.ofMillis(350)); // 3.5 intervals: 3 whole permits

        assertThat(limiter.tryAcquire(3).allowed()).isTrue();
        assertThat(limiter.tryAcquire().allowed()).isFalse();
    }

    @Test
    void idleTimeNeverGrowsTheBurstBeyondItsSize() {
        ticker.advance(Duration.ofHours(1));

        assertThat(limiter.tryAcquire(10).allowed()).isTrue();
        assertThat(limiter.tryAcquire().allowed()).isFalse();
    }

    @Test
    void aSmallBurstSmoothsTrafficToTheSustainedRate() {
        RateLimiter smooth = RateLimiter.tokenBucket(RateLimit.perSecond(10).withBurst(1), ticker);

        assertThat(smooth.tryAcquire().allowed()).isTrue();
        assertThat(smooth.tryAcquire().allowed()).isFalse();
        ticker.advance(Duration.ofMillis(100));
        assertThat(smooth.tryAcquire().allowed()).isTrue();
    }

    @Test
    void keepsWorkingWhenTheClockValueWrapsAround() {
        // System.nanoTime() can return any long, including values about to overflow.
        FakeTicker nearOverflow = new FakeTicker(Long.MAX_VALUE - Duration.ofMillis(50).toNanos());
        RateLimiter wrapping = RateLimiter.tokenBucket(RateLimit.perSecond(10), nearOverflow);

        wrapping.tryAcquire(10);
        nearOverflow.advance(Duration.ofMillis(100));

        assertThat(wrapping.tryAcquire().allowed()).isTrue();
        assertThat(wrapping.tryAcquire().allowed()).isFalse();
    }

    @Test
    void rejectsRequestsThatCanNeverSucceed() {
        assertThatThrownBy(() -> limiter.tryAcquire(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter.tryAcquire(11))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exceed");
    }

    @Test
    void neverGrantsMoreThanTheBurstUnderContention() throws InterruptedException {
        // Time is frozen, so nothing refills: exactly 10 permits exist, however many threads race.
        AtomicInteger granted = new AtomicInteger();

        runConcurrently(16, () -> {
            for (int i = 0; i < 1_000; i++) {
                if (limiter.tryAcquire().allowed()) {
                    granted.incrementAndGet();
                }
            }
        });

        assertThat(granted).hasValue(10);
    }
}
