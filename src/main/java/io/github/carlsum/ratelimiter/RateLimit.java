package io.github.carlsum.ratelimiter;

import java.time.Duration;
import java.util.Objects;

/**
 * How many permits are allowed per period, and how many may be taken back to back.
 *
 * <p>{@code permits} per {@code period} is the sustained rate. {@code burst} is the most permits
 * that can be taken at once after a quiet spell; by default it equals {@code permits}.
 *
 * @param permits permits allowed per period; must be positive
 * @param period length of the period; must be positive
 * @param burst most permits available at once; must be positive
 */
public record RateLimit(long permits, Duration period, long burst) {

    /** Longest supported burst window (about 73 years), so time arithmetic can never overflow. */
    private static final long MAX_TOLERANCE_NANOS = Long.MAX_VALUE / 4;

    public RateLimit {
        Objects.requireNonNull(period, "period");
        if (permits <= 0) {
            throw new IllegalArgumentException("permits must be positive: " + permits);
        }
        if (burst <= 0) {
            throw new IllegalArgumentException("burst must be positive: " + burst);
        }
        if (period.isNegative() || period.isZero()) {
            throw new IllegalArgumentException("period must be positive: " + period);
        }
        long periodNanos;
        try {
            periodNanos = period.toNanos();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("period is too long: " + period, e);
        }
        long interval = periodNanos / permits;
        if (interval == 0) {
            throw new IllegalArgumentException("rate is too high: more than one permit per nanosecond");
        }
        if (burst > MAX_TOLERANCE_NANOS / interval) {
            throw new IllegalArgumentException("burst is too large for this rate: " + burst);
        }
    }

    /** {@code permits} per {@code period}, with a burst of {@code permits}. */
    public static RateLimit of(long permits, Duration period) {
        return new RateLimit(permits, period, permits);
    }

    public static RateLimit perSecond(long permits) {
        return of(permits, Duration.ofSeconds(1));
    }

    public static RateLimit perMinute(long permits) {
        return of(permits, Duration.ofMinutes(1));
    }

    /** The same rate with a different burst size. */
    public RateLimit withBurst(long burst) {
        return new RateLimit(permits, period, burst);
    }

    /**
     * Nanoseconds between permits at the sustained rate. Rounded down, so the real rate is at most
     * a fraction of a nanosecond per permit faster than configured.
     */
    long emissionIntervalNanos() {
        return period.toNanos() / permits;
    }
}
