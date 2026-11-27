# rate-limiter

[![CI](https://github.com/carlsum/rate-limiter/actions/workflows/ci.yml/badge.svg)](https://github.com/carlsum/rate-limiter/actions/workflows/ci.yml)

Lock-free, in-process rate limiting for the JVM, with no runtime dependencies.

- **Token bucket** implemented with GCRA: the whole state is one `long`, updated with compare-and-set.
- **Sliding window counter**: about N requests in any rolling period, in constant memory.
- **Per-key limiting** (per user, API key or IP) with eviction that is safe while requests are in flight.
- **Exact `retryAfter`** on every denial, ready for HTTP `429` + `Retry-After` responses.

## Installation

Published through [JitPack](https://jitpack.io/#carlsum/rate-limiter). Requires Java 17+.

```xml
<repositories>
  <repository>
    <id>jitpack.io</id>
    <url>https://jitpack.io</url>
  </repository>
</repositories>

<dependency>
  <groupId>com.github.carlsum</groupId>
  <artifactId>rate-limiter</artifactId>
  <version>v0.1.1</version>
</dependency>
```

## Usage

```java
RateLimiter limiter = RateLimiter.tokenBucket(RateLimit.perSecond(100).withBurst(20));

RateLimitDecision decision = limiter.tryAcquire();
if (!decision.allowed()) {
    response.setStatus(429);
    response.setHeader("Retry-After", String.valueOf(decision.retryAfter().toSeconds() + 1));
}
```

Per key:

```java
KeyedRateLimiter<String> perApiKey = KeyedRateLimiter.tokenBucket(RateLimit.perMinute(600));
scheduler.scheduleAtFixedRate(perApiKey::evictIdle, 1, 1, TimeUnit.MINUTES);

if (!perApiKey.tryAcquire(apiKey).allowed()) { ... }
```

## Choosing an algorithm

| | Token bucket | Sliding window |
|---|---|---|
| Rule | Average rate, with bursts up to `burst` | At most about N in any rolling period |
| Good for | APIs, where short bursts are fine | Quotas: "100 messages per hour" |
| State | One `long` (lock-free) | Three fields (short lock) |

A plain **fixed window** ("reset the count every minute") is not offered on purpose. A client can use
the full limit at the end of one window and again at the start of the next: twice the limit within moments.

## Design notes

**GCRA instead of a classic token bucket.** A classic token bucket keeps a token count and a last-refill
time, two fields that must change together, which usually means a lock. GCRA keeps one number, the
"theoretical arrival time": when the bucket would be full again. Taking permits pushes it forward;
a request is allowed while it stays within `burst` intervals of now. One `long` means a
compare-and-set loop with no locks and no allocation, and a denial is a single read.

**A lock where it is the simpler choice.** The sliding window's state is three fields. A compare-and-set
over an immutable snapshot would allocate on every call, so a `ReentrantLock` guards a few arithmetic
operations instead. It is `ReentrantLock` rather than `synchronized` because, before JDK 24, a virtual
thread waiting on `synchronized` pins its carrier thread.

**Eviction without a race.** `KeyedRateLimiter` must forget idle keys, or memory grows with every key ever
seen. "Check it is idle, then remove it" is a race: a permit taken between the check and the removal is
forgotten, and the key gets an extra burst. Instead, eviction *retires* the limiter with the same atomic
operation that takes permits (a compare-and-set on the GCRA state, or under the window's lock). A request
that finds its limiter retired retries on a new one. A test races an evictor against 8 threads and checks
that exactly `burst` permits are ever granted.

**Testable time.** All time comes through a `Ticker`, so tests move a fake clock instead of sleeping. Times
are stored relative to the limiter's creation, which keeps them small and positive even when
`System.nanoTime()` wraps around (there's a test for that too).

## Building

Requires Java 17+ and Maven.

```
mvn verify
```

## Possible next steps

- A distributed backend (Redis with a Lua script, or PostgreSQL) for limits shared across instances
- JMH benchmarks comparing GCRA, the lock-based window and a `synchronized` token bucket under contention
- A blocking `acquire(timeout)` built on `retryAfter`
- A Spring Boot starter: a servlet filter plus Micrometer metrics for allowed and denied requests

## License

[MIT](LICENSE)
