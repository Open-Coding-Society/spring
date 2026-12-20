package com.open.spring.mvc.aiconnections;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import com.open.spring.mvc.aiconnections.AiHouseHealth.Schedule;
import com.open.spring.mvc.aiconnections.AiHouseModelRoster.Outcome;
import static org.junit.jupiter.api.Assertions.*;

class AiHouseModelRosterTest {
    private static final Instant START = Instant.parse("2026-03-02T15:00:00Z");
    private static final String URL = "https://ai.test/v1";
    private static final Duration TEN_MINUTES = Duration.ofMinutes(10);
    private AiHouseModelRoster roster;

    @BeforeEach void setup() {
        roster = new AiHouseModelRoster(Schedule.DEFAULT, Clock.fixed(START, ZoneOffset.UTC));
        roster.listed(URL, List.of("qwen", "bonsai", "inkling"));
    }

    private void at(Instant now) {
        roster.setClock(Clock.fixed(now, ZoneOffset.UTC));
    }

    private AiHouseModelRoster.ModelRecord record(String model) {
        return roster.snapshot().models().stream().filter(r -> r.model().equals(model)).findFirst().orElseThrow();
    }

    @Test void theServersOrderIsTheTryOrder() {
        assertEquals(List.of("qwen", "bonsai", "inkling"), roster.order(URL));
        assertEquals(List.of(), roster.order("https://other.test/v1"));
    }

    @Test void aFailedModelIsTriedLastForAWideningWaitAndAnAnswerBringsItBack() {
        roster.failed("qwen", Outcome.UNAVAILABLE);
        assertEquals(List.of("bonsai", "inkling", "qwen"), roster.order(URL));
        assertEquals(START.plus(TEN_MINUTES), record("qwen").movedToEndUntil());

        roster.failed("qwen", Outcome.UNAVAILABLE); // Another request failing together adds no strike.
        assertEquals(1, record("qwen").strikes());
        assertEquals(2, record("qwen").failures());

        at(START.plus(TEN_MINUTES));
        assertEquals(List.of("qwen", "bonsai", "inkling"), roster.order(URL));
        roster.failed("qwen", Outcome.UNAVAILABLE);
        assertEquals(START.plus(TEN_MINUTES).plus(Duration.ofMinutes(20)), record("qwen").movedToEndUntil());

        roster.answered("qwen", 1200);
        assertEquals(List.of("qwen", "bonsai", "inkling"), roster.order(URL));
        assertEquals(0, record("qwen").strikes());
        assertEquals("answered", record("qwen").lastOutcome());
    }

    @Test void aTimeoutWaitsAnHourThenTwo() {
        roster.failed("bonsai", Outcome.TIMED_OUT);
        assertEquals(START.plus(Duration.ofMinutes(60)), record("bonsai").movedToEndUntil());
        Instant later = START.plus(Duration.ofMinutes(60));
        at(later);
        roster.failed("bonsai", Outcome.TIMED_OUT);
        assertEquals(later.plus(Duration.ofMinutes(120)), record("bonsai").movedToEndUntil());
        assertEquals("timed_out", record("bonsai").lastOutcome());
    }

    @ParameterizedTest @EnumSource(value = Outcome.class, names = {"BUSY", "TOO_SLOW", "OTHER"})
    void failuresThatDontShowTheModelIsDownNeverMoveIt(Outcome outcome) {
        roster.failed("qwen", outcome);
        roster.failed("qwen", outcome);
        assertEquals(List.of("qwen", "bonsai", "inkling"), roster.order(URL));
        assertNull(record("qwen").movedToEndUntil());
        assertEquals(0, record("qwen").strikes());
        assertEquals(outcome == Outcome.BUSY ? 2 : 0, record("qwen").busy());
        assertEquals(outcome == Outcome.BUSY ? 0 : 2, record("qwen").failures());
    }

    @Test void speedIsAveragedOverAnswersButNeverChangesTheOrder() {
        roster.answered("inkling", 100);
        roster.answered("inkling", 300);
        roster.answered("qwen", 9000);
        assertEquals(200L, record("inkling").averageMs());
        assertEquals(2, record("inkling").answers());
        assertNull(record("bonsai").averageMs());
        assertEquals(List.of("qwen", "bonsai", "inkling"), roster.order(URL));
    }

    @Test void aModelTheServerRefusesIsLeftOutUntilTheListIsReadAgain() {
        roster.answered("qwen", 100);
        roster.unlisted("qwen");
        assertEquals(List.of("bonsai", "inkling"), roster.order(URL));
        roster.listed(URL, List.of("qwen", "bonsai", "inkling"));
        assertEquals(List.of("qwen", "bonsai", "inkling"), roster.order(URL));
        assertEquals(0, record("qwen").answers()); // Its record was dropped with it.
    }

    @Test void aNewListDropsUnlistedModelsAndANewServerForgetsEverything() {
        roster.failed("qwen", Outcome.UNAVAILABLE);
        roster.answered("bonsai", 100);
        roster.listed(URL, List.of("bonsai", "qwen4"));
        assertEquals(List.of("bonsai", "qwen4"), roster.order(URL));
        assertEquals(1, record("bonsai").answers());

        roster.listed("https://other.test/v1", List.of("bonsai"));
        assertEquals(0, roster.snapshot().models().get(0).answers());
        assertFalse(roster.hasList(URL));
        assertTrue(roster.needsRefresh(URL, TEN_MINUTES));
    }

    @Test void theListIsReadAgainOnScheduleAndAFailedReadKeepsTheOldOneUntilTheNext() {
        assertFalse(roster.needsRefresh(URL, TEN_MINUTES));
        at(START.plus(TEN_MINUTES));
        assertTrue(roster.needsRefresh(URL, TEN_MINUTES));
        roster.keptList();
        assertFalse(roster.needsRefresh(URL, TEN_MINUTES));
        assertTrue(roster.hasList(URL));
        assertEquals(START, roster.snapshot().listedAt()); // The page still shows when it was really read.
        roster.expire();
        assertTrue(roster.needsRefresh(URL, TEN_MINUTES));
    }
}
