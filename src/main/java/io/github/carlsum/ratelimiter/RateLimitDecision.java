package io.github.carlsum.ratelimiter;

import java.time.Duration;
import java.util.Objects;

/**
 * The result of asking a rate limiter for permits.
 *
 * <p>The fields map directly onto HTTP rate limit responses: a denial becomes a {@code 429} with
 * a {@code Retry-After} header, and {@code remaining} fills {@code RateLimit-Remaining}.
 *
 * @param allowed whether the permits were granted
 * @param remaining permits that could still be granted right now, after this decision
 * @param retryAfter if denied, how long until the same request would be allowed, assuming no other
 *     traffic in the meantime; {@link Duration#ZERO} if allowed
 */
public record RateLimitDecision(boolean allowed, long remaining, Duration retryAfter) {

    public RateLimitDecision {
        Objects.requireNonNull(retryAfter, "retryAfter");
        if (remaining < 0) {
            throw new IllegalArgumentException("remaining must not be negative: " + remaining);
        }
        if (allowed && !retryAfter.isZero()) {
            throw new IllegalArgumentException("an allowed decision has no retryAfter");
        }
        if (!allowed && (retryAfter.isZero() || retryAfter.isNegative())) {
            throw new IllegalArgumentException("a denied decision needs a positive retryAfter");
        }
    }

    static RateLimitDecision allow(long remaining) {
        return new RateLimitDecision(true, remaining, Duration.ZERO);
    }

    static RateLimitDecision deny(long remaining, Duration retryAfter) {
        return new RateLimitDecision(false, remaining, retryAfter);
    }
}
