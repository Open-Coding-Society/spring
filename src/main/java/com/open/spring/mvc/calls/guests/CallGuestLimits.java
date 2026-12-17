package com.open.spring.mvc.calls.guests;

import java.time.Duration;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.security.CallRateLimits;
import com.open.spring.mvc.calls.security.TrustedClientAddress;

import jakarta.servlet.http.HttpServletRequest;

/**
 * How often guests may ask. The free routes (invite-info, join) and the booth routes are counted per
 * address, the socket's peer or the X-Real-IP a trusted proxy set, so a header a client writes itself never
 * buys more tries. A guest's mesh beat, signal and state skip the site's limit (they run all through a
 * talk), so each key has its own small buckets instead. Past a limit: 429 SLOW_DOWN with Retry-After.
 */
@Component
public class CallGuestLimits {

    /** Tries one address gets at once on the free routes; then one every ADDRESS_INTERVAL. */
    static final int ADDRESS_BURST = 20;
    static final Duration ADDRESS_INTERVAL = Duration.ofSeconds(3);
    /** A whole class behind one school address may watch booths: their polls get a larger bucket. */
    static final int BOOTH_BURST = 120;
    static final Duration BOOTH_INTERVAL = Duration.ofMillis(250);
    /** A page beats every few seconds; a burst covers a reconnect. */
    static final int BEAT_BURST = 6;
    static final Duration BEAT_INTERVAL = Duration.ofSeconds(2);
    /** Offers and candidates come in bursts while connections start. */
    static final int SIGNAL_BURST = 120;
    static final Duration SIGNAL_INTERVAL = Duration.ofMillis(100);
    static final int STATE_BURST = 20;
    static final Duration STATE_INTERVAL = Duration.ofMillis(500);

    private final CallRateLimits limits;
    private final TrustedClientAddress addresses;

    public CallGuestLimits(CallRateLimits limits, TrustedClientAddress addresses) {
        this.limits = limits;
        this.addresses = addresses;
    }

    /** One try at the free invite routes from this request's address. */
    public void invite(HttpServletRequest request) {
        take("guests-invite:" + addresses.of(request), ADDRESS_INTERVAL, ADDRESS_BURST);
    }

    /** One booth list or watch from this request's address. */
    public void booths(HttpServletRequest request) {
        take("guests-booths:" + addresses.of(request), BOOTH_INTERVAL, BOOTH_BURST);
    }

    /** One mesh request for this guest: beat, signal and state each have their own bucket. */
    public void mesh(String principal, String step) {
        switch (step) {
            case "beat" -> take("guests-mesh:" + principal + ":beat", BEAT_INTERVAL, BEAT_BURST);
            case "signal" -> take("guests-mesh:" + principal + ":signal", SIGNAL_INTERVAL, SIGNAL_BURST);
            case "state" -> take("guests-mesh:" + principal + ":state", STATE_INTERVAL, STATE_BURST);
            default -> {
                // join, hello and leave go through the site's own limit
            }
        }
    }

    private void take(String key, Duration interval, int burst) {
        Duration wait = limits.take(key, interval, burst);
        if (!wait.isZero()) {
            throw new CallException(HttpStatus.TOO_MANY_REQUESTS, "SLOW_DOWN", CallRateLimits.retryAfterSeconds(wait));
        }
    }
}
