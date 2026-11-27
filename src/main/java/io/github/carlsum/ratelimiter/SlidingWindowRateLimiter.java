package io.github.carlsum.ratelimiter;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A sliding window counter: allows about {@code permits} in any rolling {@code period}.
 *
 * <p>Time is cut into fixed windows one period long, and only two counts are kept: the current
 * window's and the previous window's. The usage in the rolling period ending now is estimated by
 * assuming the previous window's permits were spread evenly across it:
 *
 * <pre>
 * estimate = previous * (share of the previous window still inside the rolling period) + current
 * </pre>
 *
 * <p>This fixes the main flaw of plain fixed windows, where a client can use the whole limit at
 * the end of one window and again at the start of the next, twice the limit within moments. It
 * does so in constant memory, unlike keeping a timestamp for every request.
 *
 * <p>The state is three fields that change together, so a lock guards it instead of
 * compare-and-set. The locked section is a few arithmetic operations. It is a
 * {@link ReentrantLock} rather than {@code synchronized} because before JDK 24 a virtual thread
 * waiting on a {@code synchronized} block pins its carrier thread.
 */
final class SlidingWindowRateLimiter implements RetirableRateLimiter {

    private final Ticker ticker;
    private final long origin;
    private final long windowNanos;
    private final long limit;
    private final ReentrantLock lock = new ReentrantLock();

    // All guarded by lock.
    private long windowIndex;
    private long previousCount;
    private long currentCount;
    private boolean retired;

    SlidingWindowRateLimiter(RateLimit limit, Ticker ticker) {
        Objects.requireNonNull(limit, "limit");
        if (limit.burst() != limit.permits()) {
            throw new IllegalArgumentException(
                    "a sliding window has no separate burst size; use a token bucket to allow bursts");
        }
        this.ticker = Objects.requireNonNull(ticker, "ticker");
        this.origin = ticker.read();
        this.windowNanos = limit.period().toNanos();
        this.limit = limit.permits();
    }

    @Override
    public RateLimitDecision tryAcquireIfLive(int permits) {
        RetirableRateLimiter.checkPermits(permits, limit);
        lock.lock();
        try {
            if (retired) {
                return null;
            }
            long elapsed = ticker.read() - origin;
            advanceTo(elapsed);
            long intoWindow = elapsed - windowIndex * windowNanos;
            // Multiply before dividing so that whole-number cases are computed exactly.
            double estimate = (double) previousCount * (windowNanos - intoWindow) / windowNanos + currentCount;
            if (estimate + permits <= limit) {
                currentCount += permits;
                return RateLimitDecision.allow((long) (limit - estimate - permits));
            }
            return RateLimitDecision.deny((long) Math.max(0, limit - estimate), retryAfter(permits, intoWindow));
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean retireIfAtRest() {
        lock.lock();
        try {
            if (!retired) {
                advanceTo(ticker.read() - origin);
                retired = previousCount == 0 && currentCount == 0;
            }
            return retired;
        } finally {
            lock.unlock();
        }
    }

    /** Moves to the window containing {@code elapsed}, shifting the counts as windows pass. */
    private void advanceTo(long elapsed) {
        long index = elapsed / windowNanos;
        if (index == windowIndex) {
            return;
        }
        previousCount = index == windowIndex + 1 ? currentCount : 0;
        currentCount = 0;
        windowIndex = index;
    }

    /**
     * How long until {@code permits} would fit, if nothing else is taken meanwhile. The estimate
     * only goes down as the previous window slides out, so this solves for the moment it has gone
     * down far enough.
     */
    private Duration retryAfter(int permits, long intoWindow) {
        double w = windowNanos;
        long roomInCurrent = limit - currentCount - permits;
        double waitNanos;
        if (roomInCurrent >= 0) {
            // It fits later in this window, once enough of the previous window has slid out
            // (previousCount is positive here, otherwise the request would have been allowed):
            //   previous * (w - t) / w <= roomInCurrent   =>   t >= w - roomInCurrent * w / previous
            waitNanos = (w - roomInCurrent * w / previousCount) - intoWindow;
        } else {
            // This window alone is already too full (so currentCount is positive). In the next
            // window, this window's count becomes the "previous" count:
            //   current * (w - t) / w + permits <= limit   =>   t >= w - (limit - permits) * w / current
            double intoNextWindow = w - (limit - permits) * w / currentCount;
            waitNanos = (w - intoWindow) + Math.max(0, intoNextWindow);
        }
        return Duration.ofNanos(Math.max(1, (long) Math.ceil(waitNanos)));
    }
}
