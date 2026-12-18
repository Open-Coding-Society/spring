package com.open.spring.mvc.github;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Every GitHub request the server makes comes out of this one budget, advice's included. GitHub reports what
 * is left of its hour in each answer's X-RateLimit headers: a person's read (ASKED) stops at calls.github.floor
 * left and a read nobody asked for (BACKGROUND) at calls.github.background-floor, so people always have
 * requests kept for them. Without a token the server also counts its own requests, at most
 * calls.github.per-hour-without-token in any hour, and BACKGROUND reads never run unless
 * calls.github.background-without-token. A limit answer (403 with none left, 429, or a secondary limit's
 * Retry-After) stops every read until GitHub's time. Refusals are BUSY with Retry-After, never less than
 * 30 seconds. In memory: a restart forgets it, which at worst spends part of a fresh hour.
 */
@Component
public class GitHubBudget {

    /** Who wants the read: a person waiting for it, or a watcher nobody is waiting for. */
    public enum Priority { ASKED, BACKGROUND }

    private static final Duration HOUR = Duration.ofHours(1);
    private static final int LEAST_WAIT_SECONDS = 30;
    // GitHub asks a secondary limit that sends no Retry-After to wait at least a minute.
    private static final int SECONDARY_WAIT_SECONDS = 60;

    private final GitHubProperties properties;
    private final boolean hasToken;
    private final Clock clock;
    private final Deque<Instant> asked = new ArrayDeque<>();
    private Integer reportedLeft;
    private Instant reportedReset;
    private Instant blockedUntil;

    @Autowired
    public GitHubBudget(GitHubProperties properties, GitHubApi api) {
        this(properties, api.hasToken(), Clock.systemUTC());
    }

    public GitHubBudget(GitHubProperties properties, boolean hasToken, Clock clock) {
        this.properties = properties;
        this.hasToken = hasToken;
        this.clock = clock;
    }

    /** Whether reads nobody asked for may run at all on this server (the pages' githubLive). */
    public boolean backgroundAllowed() {
        return hasToken || properties.isBackgroundWithoutToken();
    }

    /** Spends one request at this priority, or throws BUSY with the seconds until one is free. */
    public synchronized void take(Priority priority) {
        check(priority);
        asked.addLast(clock.instant());
        if (reportedLeft != null) {
            reportedLeft = reportedLeft - 1;
        }
    }

    /** Throws BUSY when a request at this priority couldn't go now; spends nothing. */
    public synchronized void check(Priority priority) {
        Instant now = clock.instant();
        if (priority == Priority.BACKGROUND && !backgroundAllowed()) {
            throw busy(HOUR.getSeconds());
        }
        if (blockedUntil != null && blockedUntil.isAfter(now)) {
            throw busy(Duration.between(now, blockedUntil).getSeconds());
        }
        if (reportedLeft != null && reportedReset != null && reportedReset.isAfter(now)) {
            int floor = priority == Priority.ASKED ? properties.getFloor() : properties.getBackgroundFloor();
            if (reportedLeft <= floor) {
                throw busy(Duration.between(now, reportedReset).getSeconds());
            }
        }
        if (!hasToken) {
            while (!asked.isEmpty() && !asked.peekFirst().plus(HOUR).isAfter(now)) {
                asked.removeFirst();
            }
            if (asked.size() >= properties.getPerHourWithoutToken()) {
                throw busy(Duration.between(now, asked.peekFirst().plus(HOUR)).getSeconds());
            }
        }
    }

    /**
     * Reads what GitHub said in an answer's headers; true when the answer was a limit (the read that got it is
     * BUSY, and so is every read until GitHub's time).
     */
    public synchronized boolean record(int status, Map<String, List<String>> headers) {
        return record(status, headers, false);
    }

    /** The same, for an answer whose body says it is a rate limit (a secondary limit may send no header). */
    public synchronized boolean record(int status, Map<String, List<String>> headers, boolean saysRateLimit) {
        Instant now = clock.instant();
        Long left = number(headers, "x-ratelimit-remaining");
        Long reset = number(headers, "x-ratelimit-reset");
        Long retryAfter = number(headers, "retry-after");
        if (left != null && reset != null) {
            reportedLeft = (int) Math.min(left, Integer.MAX_VALUE);
            reportedReset = Instant.ofEpochSecond(reset);
        }
        boolean noneLeft = left != null && left == 0;
        boolean limited = status == 429 || (status == 403 && (noneLeft || retryAfter != null || saysRateLimit));
        if (!limited) {
            return false;
        }
        Instant until;
        if (retryAfter != null) {
            until = now.plusSeconds(retryAfter);
        } else if (noneLeft && reset != null) {
            until = Instant.ofEpochSecond(reset);
        } else {
            until = now.plusSeconds(SECONDARY_WAIT_SECONDS);
        }
        blockedUntil = blockedUntil == null || until.isAfter(blockedUntil) ? until : blockedUntil;
        return true;
    }

    /** The BUSY refusal for a person's read right now, after record() said GitHub's limit was hit. */
    public synchronized GitHubException busy() {
        Instant now = clock.instant();
        long wait = blockedUntil == null ? SECONDARY_WAIT_SECONDS : Duration.between(now, blockedUntil).getSeconds();
        return busy(wait);
    }

    private static GitHubException busy(long seconds) {
        return new GitHubException(GitHubException.Code.BUSY, (int) Math.max(LEAST_WAIT_SECONDS, Math.min(seconds, 86_400)));
    }

    private static Long number(Map<String, List<String>> headers, String name) {
        List<String> values = null;
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            if (header.getKey() != null && header.getKey().toLowerCase(Locale.ROOT).equals(name)) {
                values = header.getValue();
            }
        }
        if (values == null || values.isEmpty()) {
            return null;
        }
        try {
            long value = Long.parseLong(values.get(0).trim());
            return value < 0 ? null : value;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
