package io.github.carlsum.ratelimiter;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/** A ticker that only moves when a test moves it. */
final class FakeTicker implements Ticker {

    private final AtomicLong nanos;

    FakeTicker() {
        this(0);
    }

    FakeTicker(long startNanos) {
        this.nanos = new AtomicLong(startNanos);
    }

    @Override
    public long read() {
        return nanos.get();
    }

    void advance(Duration duration) {
        nanos.addAndGet(duration.toNanos());
    }
}
