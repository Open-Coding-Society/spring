package com.open.spring.mvc.calls.pairing;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallsProperties;

/**
 * How often each paired TV may ask, per screen: its pass every calls.displays.pass-poll-seconds and its
 * feed every calls.feed.min-poll-seconds, each 250 ms early at most, plus one extra feed poll at the
 * pollAgainAt a feed answered (a synced beat about to start). These routes skip the site-wide limit
 * (RateLimitFilter's exempt paths), so twenty TVs behind one school address never block each other.
 */
@Component
public class CallDisplayPolls {

    /** How early a poll may come: a TV's timer is never exact. */
    public static final Duration EARLY = Duration.ofMillis(250);

    private record Extra(Instant at, Instant until) {}

    private final CallsProperties properties;
    private final Map<Long, Instant> lastPass = new HashMap<>();
    private final Map<Long, Instant> lastFeed = new HashMap<>();
    private final Map<Long, Extra> extras = new HashMap<>();

    public CallDisplayPolls(CallsProperties properties) {
        this.properties = properties;
    }

    /** Takes a pass poll: Duration.ZERO when it may go ahead, else how long until it may. */
    public synchronized Duration pass(long screenId, Instant now) {
        Duration interval = Duration.ofSeconds(Math.max(1, properties.getDisplays().getPassPollSeconds()));
        return take(lastPass, screenId, now, interval);
    }

    /**
     * Takes a feed poll: the one extra expected now, or one on time; else how long until the next may come.
     * The extra is taken first, so it never moves the TV's own schedule, even when a regular poll is due too:
     * counted as the regular one, it would leave the extra for later, a newer pollAgainAt would replace it,
     * and the TV's next regular poll would be refused (a TV missing the start of a broadcast).
     */
    public synchronized Duration feed(long screenId, Instant now) {
        Extra extra = extras.get(screenId);
        if (extra != null && !now.isBefore(extra.at().minus(EARLY)) && !now.isAfter(extra.until())) {
            extras.remove(screenId);
            return Duration.ZERO;
        }
        return take(lastFeed, screenId, now, feedInterval());
    }

    /** One extra feed poll is expected at this time (a feed's pollAgainAt); it counts until the next normal poll is due. */
    public synchronized void expectExtra(long screenId, Instant at) {
        extras.put(screenId, new Extra(at, at.plus(feedInterval())));
    }

    public synchronized void forget(long screenId) {
        lastPass.remove(screenId);
        lastFeed.remove(screenId);
        extras.remove(screenId);
    }

    public synchronized void keepOnly(Set<Long> screenIds) {
        lastPass.keySet().retainAll(screenIds);
        lastFeed.keySet().retainAll(screenIds);
        extras.keySet().retainAll(screenIds);
    }

    private Duration feedInterval() {
        return Duration.ofSeconds(Math.max(1, properties.getFeed().getMinPollSeconds()));
    }

    private static Duration take(Map<Long, Instant> last, long screenId, Instant now, Duration interval) {
        Instant previous = last.get(screenId);
        Instant due = previous == null ? now : previous.plus(interval).minus(EARLY);
        if (now.isBefore(due)) {
            return Duration.between(now, due);
        }
        last.put(screenId, now);
        return Duration.ZERO;
    }
}
