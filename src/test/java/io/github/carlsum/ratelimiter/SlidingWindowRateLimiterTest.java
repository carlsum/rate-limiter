package io.github.carlsum.ratelimiter;

import static io.github.carlsum.ratelimiter.Concurrency.runConcurrently;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SlidingWindowRateLimiterTest {

    private final FakeTicker ticker = new FakeTicker();

    // About 10 in any rolling second.
    private final RateLimiter limiter = RateLimiter.slidingWindow(RateLimit.perSecond(10), ticker);

    @Test
    void allowsTheLimitWithinOneWindow() {
        assertThat(limiter.tryAcquire(10).allowed()).isTrue();
        assertThat(limiter.tryAcquire().allowed()).isFalse();
    }

    @Test
    void countsThePreviousWindowInProportionToItsOverlap() {
        limiter.tryAcquire(10);
        ticker.advance(Duration.ofMillis(1500)); // halfway into the next window: 10 * 0.5 = 5 still count

        assertThat(limiter.tryAcquire(5).allowed()).isTrue();
        assertThat(limiter.tryAcquire().allowed()).isFalse();
    }

    @Test
    void preventsTheDoubleBurstOfFixedWindowsAtTheBoundary() {
        // A plain fixed window would allow 10 just before the boundary and 10 more just after it.
        ticker.advance(Duration.ofMillis(999));
        assertThat(limiter.tryAcquire(10).allowed()).isTrue();

        ticker.advance(Duration.ofMillis(2));
        assertThat(limiter.tryAcquire().allowed()).isFalse();
    }

    @Test
    void retryAfterPointsAtTheFirstMomentTheRequestFitsInALaterWindow() {
        limiter.tryAcquire(10);

        // The next window starts at 1.0 s carrying the 10; by 1.1 s only 9 of them still count.
        RateLimitDecision denied = limiter.tryAcquire();
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfter()).isEqualTo(Duration.ofMillis(1100));

        ticker.advance(Duration.ofMillis(1100).minusNanos(1));
        assertThat(limiter.tryAcquire().allowed()).isFalse();
        ticker.advance(Duration.ofNanos(1));
        assertThat(limiter.tryAcquire().allowed()).isTrue();
    }

    @Test
    void retryAfterPointsAtTheFirstMomentTheRequestFitsInThisWindow() {
        limiter.tryAcquire(10);
        ticker.advance(Duration.ofMillis(1500));
        limiter.tryAcquire(5); // estimate is now 10 * 0.5 + 5 = 10

        // One more fits once the previous window's share drops to 4, at 1.6 s.
        RateLimitDecision denied = limiter.tryAcquire();
        assertThat(denied.retryAfter()).isEqualTo(Duration.ofMillis(100));

        ticker.advance(Duration.ofMillis(100));
        assertThat(limiter.tryAcquire().allowed()).isTrue();
    }

    @Test
    void forgetsEverythingAfterTwoQuietWindows() {
        limiter.tryAcquire(10);
        ticker.advance(Duration.ofSeconds(2));

        assertThat(limiter.tryAcquire(10).allowed()).isTrue();
    }

    @Test
    void rejectsASeparateBurstSize() {
        assertThatThrownBy(() -> RateLimiter.slidingWindow(RateLimit.perSecond(10).withBurst(20), ticker))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("token bucket");
    }

    @Test
    void neverGrantsMoreThanTheLimitUnderContention() throws InterruptedException {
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
