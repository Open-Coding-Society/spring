package com.open.spring.mvc.capstone.advice;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Keeps advice refreshes inside GitHub's unauthenticated limit: each repo's commits are kept for
 * calls.advice.cache-minutes, and the whole server makes at most calls.advice.github-per-hour uncached
 * requests in any hour. In memory: a restart forgets both, which at worst spends part of a fresh hour.
 */
@Component
public class AdviceGitHubBudget {

    private static final Duration HOUR = Duration.ofHours(1);

    private record Cached(Instant at, List<AdviceGitHub.Commit> commits) {}

    private final AdviceProperties properties;
    private final Clock clock;
    private final Deque<Instant> asked = new ArrayDeque<>();
    private final Map<String, Cached> cache = new HashMap<>();

    @Autowired
    public AdviceGitHubBudget(AdviceProperties properties) {
        this(properties, Clock.systemUTC());
    }

    public AdviceGitHubBudget(AdviceProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /** This repo's commits from the last cache-minutes, if any. */
    public synchronized Optional<List<AdviceGitHub.Commit>> cached(String repo) {
        Cached hit = cache.get(repo.toLowerCase());
        Instant now = clock.instant();
        if (hit == null || !hit.at().plus(Duration.ofMinutes(properties.getCacheMinutes())).isAfter(now)) {
            return Optional.empty();
        }
        return Optional.of(hit.commits());
    }

    /** Spends one of the hour's requests, or throws Limited with the seconds until one is free. */
    public synchronized void take() {
        Instant now = clock.instant();
        while (!asked.isEmpty() && !asked.peekFirst().plus(HOUR).isAfter(now)) {
            asked.removeFirst();
        }
        if (asked.size() >= properties.getGithubPerHour()) {
            long wait = Duration.between(now, asked.peekFirst().plus(HOUR)).getSeconds();
            throw new AdviceGitHub.Limited((int) Math.max(1, wait));
        }
        asked.addLast(now);
    }

    public synchronized void remember(String repo, List<AdviceGitHub.Commit> commits) {
        cache.put(repo.toLowerCase(), new Cached(clock.instant(), List.copyOf(commits)));
    }
}
