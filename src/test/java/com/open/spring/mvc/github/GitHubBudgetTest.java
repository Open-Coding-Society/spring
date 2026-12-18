package com.open.spring.mvc.github;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.open.spring.mvc.calls.ManualCallScheduler;
import com.open.spring.mvc.github.GitHubBudget.Priority;

/** One budget for every GitHub read on the server, advice's included. */
class GitHubBudgetTest {

    private final ManualCallScheduler.TestClock clock = new ManualCallScheduler().clock;
    private final GitHubProperties properties = new GitHubProperties();

    private static Map<String, List<String>> headers(Object... pairs) {
        java.util.Map<String, List<String>> out = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < pairs.length; i += 2) {
            out.put((String) pairs[i], List.of(String.valueOf(pairs[i + 1])));
        }
        return out;
    }

    private long resetIn(Duration duration) {
        return clock.instant().plus(duration).getEpochSecond();
    }

    private static GitHubException busy(Runnable action) {
        GitHubException refused = assertThrows(GitHubException.class, action::run);
        assertEquals(GitHubException.Code.BUSY, refused.getCode());
        return refused;
    }

    @Test
    void withoutATokenTheServerAsksAtMostPerHourWithoutTokenInAnyHour() {
        GitHubBudget budget = new GitHubBudget(properties, false, clock);
        for (int i = 0; i < 50; i++) {
            budget.take(Priority.ASKED);
        }

        GitHubException refused = busy(() -> budget.take(Priority.ASKED));
        assertEquals(3600, refused.getRetryAfterSeconds(), "the oldest of the hour's requests frees up in an hour");

        clock.advance(Duration.ofMinutes(61));
        assertDoesNotThrow(() -> budget.take(Priority.ASKED));
    }

    @Test
    void checkingTheBudgetSpendsNothing() {
        GitHubBudget budget = new GitHubBudget(properties, false, clock);
        for (int i = 0; i < 200; i++) {
            budget.check(Priority.ASKED);
        }
        assertDoesNotThrow(() -> budget.take(Priority.ASKED));
    }

    @Test
    void askedReadsStopAtTheFloorGitHubReports() {
        GitHubBudget budget = new GitHubBudget(properties, true, clock);
        budget.record(200, headers("x-ratelimit-remaining", 6, "x-ratelimit-reset", resetIn(Duration.ofMinutes(20))));

        budget.take(Priority.ASKED);
        GitHubException refused = busy(() -> budget.take(Priority.ASKED));
        assertEquals(1200, refused.getRetryAfterSeconds(), "until GitHub's hour resets");

        clock.advance(Duration.ofMinutes(21));
        assertDoesNotThrow(() -> budget.take(Priority.ASKED), "a new hour, whatever was left");
    }

    @Test
    void backgroundReadsStopLongBeforeAskedOnes() {
        GitHubBudget budget = new GitHubBudget(properties, true, clock);
        budget.record(200, headers("x-ratelimit-remaining", 300, "x-ratelimit-reset", resetIn(Duration.ofMinutes(30))));

        busy(() -> budget.take(Priority.BACKGROUND));
        assertDoesNotThrow(() -> budget.take(Priority.ASKED), "a person asking still gets the requests kept for them");
        assertTrue(budget.backgroundAllowed());
    }

    @Test
    void noBackgroundReadsWithoutATokenUnlessASettingAllowsThem() {
        GitHubBudget budget = new GitHubBudget(properties, false, clock);
        assertFalse(budget.backgroundAllowed());
        busy(() -> budget.take(Priority.BACKGROUND));

        properties.setBackgroundWithoutToken(true);
        GitHubBudget allowed = new GitHubBudget(properties, false, clock);
        assertTrue(allowed.backgroundAllowed());
        assertDoesNotThrow(() -> allowed.take(Priority.BACKGROUND));
    }

    @Test
    void gitHubsOwnLimitAnswersMakeEveryReadWaitUntilItsReset() {
        GitHubBudget budget = new GitHubBudget(properties, true, clock);

        assertTrue(budget.record(403, headers("x-ratelimit-remaining", 0, "x-ratelimit-reset", resetIn(Duration.ofMinutes(12)))));
        assertEquals(720, busy(() -> budget.take(Priority.ASKED)).getRetryAfterSeconds());
    }

    @Test
    void aTooManyRequestsAnswerWaitsItsRetryAfter() {
        GitHubBudget budget = new GitHubBudget(properties, true, clock);

        assertTrue(budget.record(429, headers("retry-after", 90)));
        assertEquals(90, busy(() -> budget.take(Priority.ASKED)).getRetryAfterSeconds());
        clock.advance(Duration.ofSeconds(91));
        assertDoesNotThrow(() -> budget.take(Priority.ASKED));
    }

    @Test
    void aSecondaryLimitWaitsItsRetryAfterAndNeverLessThanHalfAMinute() {
        GitHubBudget budget = new GitHubBudget(properties, true, clock);

        assertTrue(budget.record(403, headers("retry-after", 5, "x-ratelimit-remaining", 4000)));
        assertEquals(30, busy(() -> budget.take(Priority.ASKED)).getRetryAfterSeconds());
    }

    @Test
    void anOrdinaryRefusalIsNotALimit() {
        GitHubBudget budget = new GitHubBudget(properties, true, clock);

        assertFalse(budget.record(403, headers("x-ratelimit-remaining", 4000, "x-ratelimit-reset", resetIn(Duration.ofMinutes(5)))));
        assertFalse(budget.record(404, headers()));
        assertDoesNotThrow(() -> budget.take(Priority.ASKED));
    }

    @Test
    void theOwnCountStillAppliesWhenGitHubReportsPlentyWithoutAToken() {
        GitHubBudget budget = new GitHubBudget(properties, false, clock);
        budget.record(200, headers("x-ratelimit-remaining", 59, "x-ratelimit-reset", resetIn(Duration.ofMinutes(59))));
        for (int i = 0; i < 50; i++) {
            budget.take(Priority.ASKED);
        }
        busy(() -> budget.take(Priority.ASKED));
    }
}
