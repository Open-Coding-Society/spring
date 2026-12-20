package com.open.spring.mvc.aiconnections;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.OptionalLong;

/**
 * Whether the house model server is in service, like a phone that has lost signal. A failure that
 * shows the server is down takes it out of service: the connection failed, the server listed no
 * models, or every listed model failed in a way that shows it is down. One model failing alone only
 * moves that model to the end of the order (see AiHouseModelRoster). Out of service, real work skips
 * the server and a short background check looks for it again on a widening schedule. A passed check
 * brings it back but keeps the strikes, so a server that answers the check yet keeps failing real
 * work waits longer each time. Only a usable answer, or an admin, clears the strikes. Thread-safe;
 * the clock is the only source of time.
 */
public final class AiHouseHealth {

    /** Why the server is out of service. The reason is the router's skip reason. */
    public enum Trouble {
        /**
         * Found fast: the connection failed, or the model list or every model got 502, 503, or the
         * gateway's word that no copy of the model runs or can be reached.
         */
        UNREACHABLE("server_unreachable"),
        /**
         * Connected but silent: background work waited its full timeout on every model or on the
         * model list, or the gateway stopped waiting (408 or 504).
         */
        NOT_RESPONDING("server_not_responding"),
        /** The server offers no models to this key (it listed none, or refused every one it listed). */
        NO_MODELS("no_models_listed");

        private final String reason;

        Trouble(String reason) {
            this.reason = reason;
        }

        public String reason() {
            return reason;
        }
    }

    /**
     * The wait before each check. The first wait is the trouble's own; each strike doubles it, up
     * to the longest. Defaults: unreachable or no models 10, 20, 40, 80, 160, then 240 minutes; not
     * responding 60, 120, then 240 minutes. The model roster uses the same waits for one model.
     */
    public record Schedule(Duration unreachable, Duration notResponding, Duration longest, Duration checkTimeout) {
        public static final Schedule DEFAULT = new Schedule(Duration.ofMinutes(10), Duration.ofMinutes(60),
                Duration.ofMinutes(240), Duration.ofSeconds(60));

        public Schedule {
            for (Duration value : new Duration[] {unreachable, notResponding, longest, checkTimeout}) {
                if (value == null || value.isZero() || value.isNegative()) {
                    throw new IllegalArgumentException("House health waits must be positive.");
                }
            }
            if (longest.compareTo(unreachable) < 0 || longest.compareTo(notResponding) < 0) {
                throw new IllegalArgumentException("The longest house health wait can't be shorter than a first wait.");
            }
        }

        Duration waitAfter(Trouble trouble, int strikes) {
            Duration first = trouble == Trouble.NOT_RESPONDING ? notResponding : unreachable;
            Duration wait = first;
            for (int strike = 1; strike < strikes && wait.compareTo(longest) < 0; strike++) {
                wait = wait.multipliedBy(2);
            }
            return wait.compareTo(longest) > 0 ? longest : wait;
        }
    }

    /** What the AI queue page shows. Times are null when they don't apply. */
    public record Snapshot(boolean inService, String trouble, int strikes, Instant nextCheckAt, Instant lastCheckAt,
            Boolean lastCheckPassed) {
    }

    private final Schedule schedule;
    private Clock clock;
    private int strikes;
    private Trouble trouble;
    private Instant nextCheckAt;
    private Instant lastCheckAt;
    private Boolean lastCheckPassed;
    // Changes whenever the server leaves or re-enters service, or an admin resets it, so a request or
    // check that finishes in a later period than it started in is ignored.
    private long period;

    public AiHouseHealth(Schedule schedule, Clock clock) {
        this.schedule = schedule;
        this.clock = clock;
    }

    public Schedule schedule() {
        return schedule;
    }

    synchronized void setClock(Clock clock) {
        this.clock = clock;
    }

    public synchronized boolean inService() {
        return trouble == null;
    }

    /** The current service period, read when a request starts and passed back if it finds the server down. */
    public synchronized long period() {
        return period;
    }

    /** Why the server is out of service, or null while it is in service. */
    public synchronized Trouble trouble() {
        return trouble;
    }

    /** When the next check runs, or null while in service. */
    public synchronized Instant nextCheckAt() {
        return nextCheckAt;
    }

    /** The server gave real work a usable answer, so it is in service and its strikes are cleared. */
    public synchronized void answered() {
        strikes = 0;
        if (trouble != null) {
            trouble = null;
            nextCheckAt = null;
            period++;
        }
    }

    /**
     * Real work that started in {@code startedIn} found the server down. Requests from an earlier
     * period don't count: several that time out together would otherwise push the next check hours
     * away, and one that started before a passed check or a reset says nothing about the server now.
     */
    public synchronized void failed(long startedIn, Trouble found) {
        if (startedIn != period || trouble != null) {
            return;
        }
        strikes++;
        period++;
        trouble = found;
        nextCheckAt = clock.instant().plus(schedule.waitAfter(found, strikes));
    }

    /** The period to check now, or empty when the server is in service or the check isn't due. */
    public synchronized OptionalLong dueCheck() {
        if (trouble == null || clock.instant().isBefore(nextCheckAt)) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(period);
    }

    /** The check answered: back in service, still on its strikes until real work succeeds. */
    public synchronized void checkPassed(long checked) {
        if (checked != period || trouble == null) {
            return;
        }
        lastCheckAt = clock.instant();
        lastCheckPassed = true;
        trouble = null;
        nextCheckAt = null;
        period++;
    }

    /** The check failed: another strike, so the next check waits longer. */
    public synchronized void checkFailed(long checked, Trouble found) {
        if (checked != period || trouble == null) {
            return;
        }
        Instant now = clock.instant();
        lastCheckAt = now;
        lastCheckPassed = false;
        strikes++;
        trouble = found;
        nextCheckAt = now.plus(schedule.waitAfter(found, strikes));
    }

    /** An admin saved settings or tested the model: in service with no strikes. */
    public synchronized void reset() {
        strikes = 0;
        trouble = null;
        nextCheckAt = null;
        period++;
    }

    public synchronized Snapshot snapshot() {
        return new Snapshot(trouble == null, trouble == null ? null : trouble.reason(), strikes, nextCheckAt,
                lastCheckAt, lastCheckPassed);
    }
}
