package io.github.carlsum.ratelimiter;

/**
 * A rate limiter that {@link KeyedRateLimiter} can safely throw away while other threads may be
 * using it.
 *
 * <p>Throwing away an idle limiter and creating a new one later is only correct if the old one had
 * nothing left to remember. "Check it is idle, then remove it" is a race: another thread can take
 * a permit between the check and the removal, and that permit is forgotten. So retiring is a
 * state change inside the limiter, atomic with respect to {@link #tryAcquireIfLive}. A permit is
 * taken either before retirement (then the limiter is not at rest and is not retired) or after it
 * (then the caller sees the limiter is retired and retries on a new one).
 */
interface RetirableRateLimiter extends RateLimiter {

    /** Like {@link #tryAcquire(int)}, but returns {@code null} if this limiter has been retired. */
    RateLimitDecision tryAcquireIfLive(int permits);

    /**
     * Retires this limiter if its state is the same as a newly created one's, so that replacing
     * it with a new instance changes nothing.
     *
     * @return whether this limiter is now retired, by this call or an earlier one
     */
    boolean retireIfAtRest();

    @Override
    default RateLimitDecision tryAcquire(int permits) {
        RateLimitDecision decision = tryAcquireIfLive(permits);
        if (decision == null) {
            // Only KeyedRateLimiter retires limiters, and it never hands them out.
            throw new IllegalStateException("this rate limiter has been retired");
        }
        return decision;
    }

    static void checkPermits(int permits, long max) {
        if (permits <= 0) {
            throw new IllegalArgumentException("permits must be positive: " + permits);
        }
        if (permits > max) {
            throw new IllegalArgumentException(
                    "permits " + permits + " exceed the most this limiter can ever grant at once (" + max + ")");
        }
    }
}
