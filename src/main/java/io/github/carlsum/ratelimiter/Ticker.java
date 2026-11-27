package io.github.carlsum.ratelimiter;

/**
 * A source of monotonic time in nanoseconds.
 *
 * <p>Rate limiters read time through this interface instead of calling {@link System#nanoTime()}
 * directly, so tests can control time exactly instead of sleeping.
 */
@FunctionalInterface
public interface Ticker {

    /**
     * Returns the current time in nanoseconds from an arbitrary but fixed origin. Only the
     * difference between two readings is meaningful, and readings may wrap past
     * {@link Long#MAX_VALUE}, exactly like {@link System#nanoTime()}.
     */
    long read();

    /** A ticker backed by {@link System#nanoTime()}. */
    static Ticker system() {
        return System::nanoTime;
    }
}
