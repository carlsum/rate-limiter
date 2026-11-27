package io.github.carlsum.ratelimiter;

/**
 * Decides whether a caller may proceed, based on how many permits it has used recently.
 *
 * <p>Implementations are thread-safe and never block: a request is either granted immediately or
 * denied with a hint for when to retry. Callers that want to wait can sleep for
 * {@link RateLimitDecision#retryAfter()} themselves, which keeps the waiting policy (and any
 * timeout) in the caller's hands.
 */
public interface RateLimiter {

    /**
     * Tries to take {@code permits} permits.
     *
     * @throws IllegalArgumentException if {@code permits} is not positive, or is more than this
     *     limiter could ever grant at once
     */
    RateLimitDecision tryAcquire(int permits);

    /** Tries to take one permit. */
    default RateLimitDecision tryAcquire() {
        return tryAcquire(1);
    }

    /**
     * A token bucket: allows bursts of up to {@code limit.burst()} permits, refilling at
     * {@code limit.permits()} per {@code limit.period()}. Good for APIs, where short bursts are
     * fine as long as the average rate is respected.
     */
    static RateLimiter tokenBucket(RateLimit limit) {
        return tokenBucket(limit, Ticker.system());
    }

    /** Like {@link #tokenBucket(RateLimit)}, reading time from {@code ticker}. */
    static RateLimiter tokenBucket(RateLimit limit, Ticker ticker) {
        return new TokenBucketRateLimiter(limit, ticker);
    }

    /**
     * A sliding window: allows about {@code limit.permits()} in any rolling
     * {@code limit.period()}. Good for quotas such as "100 messages per hour".
     *
     * @throws IllegalArgumentException if {@code limit.burst()} differs from {@code limit.permits()}
     */
    static RateLimiter slidingWindow(RateLimit limit) {
        return slidingWindow(limit, Ticker.system());
    }

    /** Like {@link #slidingWindow(RateLimit)}, reading time from {@code ticker}. */
    static RateLimiter slidingWindow(RateLimit limit, Ticker ticker) {
        return new SlidingWindowRateLimiter(limit, ticker);
    }
}
