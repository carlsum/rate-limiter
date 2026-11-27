package io.github.carlsum.ratelimiter;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Rate limits each key (user ID, API key, IP address, ...) independently.
 *
 * <p>A limiter is created the first time a key is seen. Without cleanup, memory would grow with
 * every key ever seen, which is a real risk when keys come from clients (an attacker can send
 * requests from many IP addresses). Call {@link #evictIdle()} periodically, for example from a
 * {@link java.util.concurrent.ScheduledExecutorService}. It only removes limiters with no usage
 * left to remember, so eviction never lets extra requests through.
 *
 * @param <K> the key type; needs consistent {@code equals} and {@code hashCode}
 */
public final class KeyedRateLimiter<K> {

    private final ConcurrentHashMap<K, RetirableRateLimiter> limiters = new ConcurrentHashMap<>();
    private final Supplier<RetirableRateLimiter> factory;

    private KeyedRateLimiter(Supplier<RetirableRateLimiter> factory) {
        this.factory = factory;
    }

    /** A token bucket per key. See {@link RateLimiter#tokenBucket(RateLimit)}. */
    public static <K> KeyedRateLimiter<K> tokenBucket(RateLimit limit) {
        return tokenBucket(limit, Ticker.system());
    }

    public static <K> KeyedRateLimiter<K> tokenBucket(RateLimit limit, Ticker ticker) {
        return create(() -> new TokenBucketRateLimiter(limit, ticker));
    }

    /** A sliding window per key. See {@link RateLimiter#slidingWindow(RateLimit)}. */
    public static <K> KeyedRateLimiter<K> slidingWindow(RateLimit limit) {
        return slidingWindow(limit, Ticker.system());
    }

    public static <K> KeyedRateLimiter<K> slidingWindow(RateLimit limit, Ticker ticker) {
        return create(() -> new SlidingWindowRateLimiter(limit, ticker));
    }

    private static <K> KeyedRateLimiter<K> create(Supplier<RetirableRateLimiter> factory) {
        factory.get(); // fail fast on a bad configuration, not on the first request
        return new KeyedRateLimiter<>(factory);
    }

    /** Tries to take one permit for {@code key}. */
    public RateLimitDecision tryAcquire(K key) {
        return tryAcquire(key, 1);
    }

    /** Tries to take {@code permits} permits for {@code key}. */
    public RateLimitDecision tryAcquire(K key, int permits) {
        Objects.requireNonNull(key, "key");
        while (true) {
            RetirableRateLimiter limiter = limiters.computeIfAbsent(key, k -> factory.get());
            RateLimitDecision decision = limiter.tryAcquireIfLive(permits);
            if (decision != null) {
                return decision;
            }
            // evictIdle() retired this limiter after we looked it up. It had nothing worth
            // keeping, so drop it (unless evictIdle already has) and retry on a new one.
            limiters.remove(key, limiter);
        }
    }

    /**
     * Removes the limiters of keys with no usage left to remember. Safe to call while other
     * threads are taking permits.
     *
     * @return how many keys this call removed
     */
    public int evictIdle() {
        int removed = 0;
        for (Map.Entry<K, RetirableRateLimiter> entry : limiters.entrySet()) {
            RetirableRateLimiter limiter = entry.getValue();
            if (limiter.retireIfAtRest() && limiters.remove(entry.getKey(), limiter)) {
                removed++;
            }
        }
        return removed;
    }

    /** How many keys are currently tracked. */
    public int size() {
        return limiters.size();
    }
}
