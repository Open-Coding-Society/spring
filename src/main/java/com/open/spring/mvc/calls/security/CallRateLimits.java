package com.open.spring.mvc.calls.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The calls routes' own limits, for the routes the site-wide RateLimitFilter skips
 * (security.rate-limit.exempt-paths): the relay per person and channel, a TV's pass and feed per device.
 * Each key gets a small bucket that holds up to burst requests and refills one every interval, so a
 * page polling on time never trips it however many others share its address, and the long-run rate
 * is one per interval.
 */
@Component
public class CallRateLimits {

    // Above this many keys, the ones idle long enough to be full again are dropped.
    private static final int PRUNE_ABOVE = 10_000;

    private record Bucket(double tokens, Instant at, Duration interval, int burst) {
        double tokensAt(Instant now) {
            double refilled = (double) Duration.between(at, now).toNanos() / interval.toNanos();
            return Math.min(burst, tokens + Math.max(0, refilled));
        }
    }

    private final Clock clock;
    private final Map<String, Bucket> buckets = new HashMap<>();

    @Autowired
    public CallRateLimits() {
        this(Clock.systemUTC());
    }

    public CallRateLimits(Clock clock) {
        this.clock = clock;
    }

    /**
     * Takes one request for this key: Duration.ZERO when it may go ahead, else how long until it may.
     * interval is the time per request in the long run; burst how many may come at once.
     */
    public synchronized Duration take(String key, Duration interval, int burst) {
        Instant now = clock.instant();
        Bucket bucket = buckets.get(key);
        double tokens = bucket == null ? burst : bucket.tokensAt(now);
        if (tokens >= 1) {
            buckets.put(key, new Bucket(tokens - 1, now, interval, burst));
            pruneIfLarge(now);
            return Duration.ZERO;
        }
        buckets.put(key, new Bucket(tokens, now, interval, burst));
        return Duration.ofNanos((long) Math.ceil((1 - tokens) * interval.toNanos()));
    }

    /** A wait as a Retry-After header's whole seconds, never less than one. */
    public static int retryAfterSeconds(Duration wait) {
        return (int) Math.max(1, (wait.toMillis() + 999) / 1000);
    }

    private void pruneIfLarge(Instant now) {
        if (buckets.size() > PRUNE_ABOVE) {
            buckets.values().removeIf(bucket -> bucket.tokensAt(now) >= bucket.burst());
        }
    }
}
