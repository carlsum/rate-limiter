package io.github.carlsum.ratelimiter;

import static io.github.carlsum.ratelimiter.Concurrency.runConcurrently;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class KeyedRateLimiterTest {

    private final FakeTicker ticker = new FakeTicker();
    private final KeyedRateLimiter<String> limiter = KeyedRateLimiter.tokenBucket(RateLimit.perSecond(10), ticker);

    @Test
    void limitsEachKeySeparately() {
        assertThat(limiter.tryAcquire("alice", 10).allowed()).isTrue();
        assertThat(limiter.tryAcquire("alice").allowed()).isFalse();
        assertThat(limiter.tryAcquire("bob").allowed()).isTrue();
    }

    @Test
    void evictsOnlyKeysThatHaveFullyRecovered() {
        limiter.tryAcquire("alice", 10); // needs 1 s to refill
        ticker.advance(Duration.ofMillis(500));
        limiter.tryAcquire("bob", 1); // needs 100 ms to refill

        ticker.advance(Duration.ofMillis(200)); // t = 700 ms: bob has recovered, alice has not
        assertThat(limiter.evictIdle()).isEqualTo(1);
        assertThat(limiter.size()).isEqualTo(1);

        // alice's usage was kept: only 7 permits have refilled.
        assertThat(limiter.tryAcquire("alice", 7).allowed()).isTrue();
        assertThat(limiter.tryAcquire("alice").allowed()).isFalse();
    }

    @Test
    void anEvictedKeyStartsWithAFullBucket() {
        limiter.tryAcquire("alice", 10);
        ticker.advance(Duration.ofSeconds(1));

        assertThat(limiter.evictIdle()).isEqualTo(1);
        assertThat(limiter.tryAcquire("alice", 10).allowed()).isTrue();
    }

    @Test
    void slidingWindowKeysAreEvictedAfterTwoQuietWindows() {
        KeyedRateLimiter<String> windows = KeyedRateLimiter.slidingWindow(RateLimit.perSecond(10), ticker);
        windows.tryAcquire("alice");

        ticker.advance(Duration.ofSeconds(1));
        assertThat(windows.evictIdle()).isZero(); // last window's request still counts

        ticker.advance(Duration.ofSeconds(1));
        assertThat(windows.evictIdle()).isEqualTo(1);
    }

    @Test
    void rejectsABadConfigurationUpFront() {
        assertThatThrownBy(() -> KeyedRateLimiter.slidingWindow(RateLimit.perSecond(10).withBurst(20), ticker))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void evictionRacingWithRequestsNeverGrantsExtraPermits() throws InterruptedException {
        // Time is frozen and "alice" starts at rest, so evictIdle() can retire her limiter at any
        // moment until the first permit is taken. If eviction could lose a permit that was taken,
        // a new limiter would hand out a second burst and more than 10 permits would be granted.
        for (int round = 0; round < 100; round++) {
            KeyedRateLimiter<String> keyed = KeyedRateLimiter.tokenBucket(RateLimit.perSecond(10), ticker);
            AtomicInteger granted = new AtomicInteger();
            AtomicBoolean done = new AtomicBoolean();

            Thread evictor = new Thread(() -> {
                while (!done.get()) {
                    keyed.evictIdle();
                }
            });
            evictor.start();
            try {
                runConcurrently(8, () -> {
                    for (int i = 0; i < 100; i++) {
                        if (keyed.tryAcquire("alice").allowed()) {
                            granted.incrementAndGet();
                        }
                    }
                });
            } finally {
                done.set(true);
                evictor.join();
            }

            assertThat(granted).as("round %d", round).hasValue(10);
        }
    }
}
