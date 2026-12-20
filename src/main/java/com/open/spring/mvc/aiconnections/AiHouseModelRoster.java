package com.open.spring.mvc.aiconnections;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What Spring has learned about each model the house server lists. The server's list for this key
 * decides which models are used and in what order; Spring never configures model names. Spring only
 * learns which listed models answer: one that fails (no copy running, no answer in time, an unusable
 * answer) moves to the end of the order for a while, on the same widening waits as the server's
 * health, and is still tried last. A usable answer moves it back. Speed is recorded for the AI queue
 * page but never changes the order, because Spring can't judge answer quality beyond "it parsed and
 * passed the caller's checks". Kept in memory, so a restart forgets it. Thread-safe.
 */
public final class AiHouseModelRoster {

    /** What a model did that wasn't a usable answer, and the waits for moving it to the end (none: it stays). */
    enum Outcome {
        /** No copy is running or reachable (502, 503, or the gateway's 429 or 500 saying so). */
        UNAVAILABLE("unavailable", AiHouseHealth.Trouble.UNREACHABLE),
        /** Background work waited its full timeout, or the gateway stopped waiting (408, 504). */
        TIMED_OUT("timed_out", AiHouseHealth.Trouble.NOT_RESPONDING),
        /** It answered, but the answer was empty, not JSON, or failed the caller's checks. */
        INVALID_ANSWER("invalid_answer", AiHouseHealth.Trouble.UNREACHABLE),
        /** Any other 5xx: the model failed on the server's side. */
        SERVER_ERROR("server_error", AiHouseHealth.Trouble.UNREACHABLE),
        /** Missed a waiting user's time limit; it may still suit background work. */
        TOO_SLOW("too_slow", null),
        /** A rate or parallel-request limit; the model works. */
        BUSY("busy", null),
        /** Any other failure, which may be this request's own (too long, an unsupported format). */
        OTHER("failed", null);

        private final String reason;
        private final AiHouseHealth.Trouble waits;

        Outcome(String reason, AiHouseHealth.Trouble waits) {
            this.reason = reason;
            this.waits = waits;
        }
    }

    /** One model, in try order. {@code movedToEndUntil} is null unless it is at the end now. */
    public record ModelRecord(String model, int answers, int failures, int busy, Long averageMs, int strikes,
            Instant movedToEndUntil, String lastOutcome) {
    }

    /** The list and records the AI queue page shows; {@code listedAt} is null before the first list. */
    public record Snapshot(Instant listedAt, List<ModelRecord> models) {
    }

    private static final class Learned {
        private int answers;
        private int failures;
        private int busy;
        private int strikes;
        private long totalMs;
        private Instant movedToEndUntil;
        private String lastOutcome;
    }

    private final AiHouseHealth.Schedule schedule;
    private final Map<String, Learned> learned = new HashMap<>();
    private Clock clock;
    private String listedFrom;
    private List<String> listed = List.of();
    // When the list was last read, shown on the AI queue page.
    private Instant listedAt;
    // When the list was last read or kept after a failed read; the refresh timer starts here.
    private Instant settledAt;
    private boolean stale;

    AiHouseModelRoster(AiHouseHealth.Schedule schedule, Clock clock) {
        this.schedule = schedule;
        this.clock = clock;
    }

    synchronized void setClock(Clock clock) {
        this.clock = clock;
    }

    /** True before the first list from this server, after {@code ttl}, or after {@link #expire()}. */
    synchronized boolean needsRefresh(String baseUrl, Duration ttl) {
        return stale || settledAt == null || !baseUrl.equals(listedFrom)
                || !clock.instant().isBefore(settledAt.plus(ttl));
    }

    /** True when a list from this server is known, even an old one. */
    synchronized boolean hasList(String baseUrl) {
        return listedAt != null && baseUrl.equals(listedFrom);
    }

    /** Records the server's current list. Records of models no longer listed, or from another server, are dropped. */
    synchronized void listed(String baseUrl, List<String> models) {
        if (!baseUrl.equals(listedFrom)) {
            learned.clear();
        }
        listedFrom = baseUrl;
        listed = List.copyOf(models);
        listedAt = clock.instant();
        settledAt = listedAt;
        stale = false;
        learned.keySet().retainAll(listed);
    }

    /** The list couldn't be read again: keep the known one until the next refresh is due, not on every request. */
    synchronized void keptList() {
        settledAt = clock.instant();
        stale = false;
    }

    /** The listed models in the server's order, those moved to the end last. Empty with no list from this server. */
    synchronized List<String> order(String baseUrl) {
        if (!baseUrl.equals(listedFrom)) {
            return List.of();
        }
        Instant now = clock.instant();
        List<String> order = new ArrayList<>();
        List<String> moved = new ArrayList<>();
        for (String model : listed) {
            (movedToEnd(learned.get(model), now) ? moved : order).add(model);
        }
        order.addAll(moved);
        return order;
    }

    /** A usable answer: the model is back in its listed place. */
    synchronized void answered(String model, long elapsedMs) {
        Learned record = learned.computeIfAbsent(model, name -> new Learned());
        record.answers++;
        record.totalMs += Math.max(0, elapsedMs);
        record.strikes = 0;
        record.movedToEndUntil = null;
        record.lastOutcome = "answered";
    }

    /**
     * Records a failure. One that moves the model adds a strike only while it isn't already at the
     * end, so requests failing together don't push it back for hours.
     */
    synchronized void failed(String model, Outcome outcome) {
        Learned record = learned.computeIfAbsent(model, name -> new Learned());
        if (outcome == Outcome.BUSY) {
            record.busy++;
        } else {
            record.failures++;
        }
        record.lastOutcome = outcome.reason;
        Instant now = clock.instant();
        if (outcome.waits == null || movedToEnd(record, now)) {
            return;
        }
        record.strikes++;
        record.movedToEndUntil = now.plus(schedule.waitAfter(outcome.waits, record.strikes));
    }

    /**
     * The server said it doesn't offer this model although it listed it: leave it out until the list
     * is next read on schedule. Reading it again at once would retry a model the server keeps listing
     * but refusing on every request, and add a list request to a waiting user's time.
     */
    synchronized void unlisted(String model) {
        listed = listed.stream().filter(name -> !name.equals(model)).toList();
        learned.remove(model);
    }

    /** Ask for the list again on next use, keeping what was learned (an admin saved or tested the settings). */
    synchronized void expire() {
        stale = true;
    }

    public synchronized Snapshot snapshot() {
        Instant now = clock.instant();
        List<ModelRecord> models = new ArrayList<>();
        for (String model : listedFrom == null ? List.<String>of() : order(listedFrom)) {
            Learned record = learned.get(model);
            if (record == null) {
                models.add(new ModelRecord(model, 0, 0, 0, null, 0, null, null));
                continue;
            }
            models.add(new ModelRecord(model, record.answers, record.failures, record.busy,
                    record.answers == 0 ? null : record.totalMs / record.answers, record.strikes,
                    movedToEnd(record, now) ? record.movedToEndUntil : null, record.lastOutcome));
        }
        return new Snapshot(listedAt, List.copyOf(models));
    }

    private static boolean movedToEnd(Learned record, Instant now) {
        return record != null && record.movedToEndUntil != null && now.isBefore(record.movedToEndUntil);
    }
}
