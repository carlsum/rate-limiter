package io.github.carlsum.ratelimiter;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A token bucket implemented with the Generic Cell Rate Algorithm (GCRA).
 *
 * <p>A classic token bucket stores a token count and a last-refill time: two fields that must
 * change together. GCRA gets identical behavior from a single number, the "theoretical arrival
 * time" (TAT): the moment the bucket would be completely full again if nothing else happened.
 * Taking n permits pushes the TAT n emission intervals further into the future, and a request is
 * allowed as long as that keeps the TAT within {@code burst} intervals of now.
 *
 * <p>Because the whole state is one {@code long}, it is updated with a compare-and-set loop: no
 * locks and no allocation, and a denial is a single read with no write at all.
 */
final class TokenBucketRateLimiter implements RetirableRateLimiter {

    /** TAT value that marks this limiter as retired. Real TATs are never negative. */
    private static final long RETIRED = Long.MIN_VALUE;

    private final Ticker ticker;
    private final long origin;
    private final long intervalNanos;
    private final long toleranceNanos;
    private final long burst;

    /**
     * Theoretical arrival time, in nanoseconds since {@link #origin}. Measuring from our own
     * origin keeps every value small and positive, so comparisons are safe even if the raw ticker
     * value wraps around.
     */
    private final AtomicLong tat = new AtomicLong();

    TokenBucketRateLimiter(RateLimit limit, Ticker ticker) {
        Objects.requireNonNull(limit, "limit");
        this.ticker = Objects.requireNonNull(ticker, "ticker");
        this.origin = ticker.read();
        this.intervalNanos = limit.emissionIntervalNanos();
        this.burst = limit.burst();
        this.toleranceNanos = intervalNanos * burst; // RateLimit guarantees this cannot overflow
    }

    @Override
    public RateLimitDecision tryAcquireIfLive(int permits) {
        RetirableRateLimiter.checkPermits(permits, burst);
        long cost = permits * intervalNanos;
        while (true) {
            long current = tat.get();
            if (current == RETIRED) {
                return null;
            }
            long now = now();
            long start = Math.max(current, now); // a TAT in the past just means the bucket is full
            long next = start + cost;
            long allowAt = next - toleranceNanos;
            if (allowAt > now) {
                return RateLimitDecision.deny(available(now, start), Duration.ofNanos(allowAt - now));
            }
            if (tat.compareAndSet(current, next)) {
                return RateLimitDecision.allow(available(now, next));
            }
            // Another thread moved the TAT first. Loop to re-read it and decide again.
        }
    }

    @Override
    public boolean retireIfAtRest() {
        while (true) {
            long current = tat.get();
            if (current == RETIRED) {
                return true;
            }
            if (current > now()) {
                return false; // still refilling, so it has usage worth remembering
            }
            if (tat.compareAndSet(current, RETIRED)) {
                return true;
            }
        }
    }

    private long now() {
        return ticker.read() - origin;
    }

    /** Permits that could be taken at {@code now} if the TAT were {@code tat}. */
    private long available(long now, long tat) {
        return Math.max(0, (now + toleranceNanos - tat) / intervalNanos);
    }
}
