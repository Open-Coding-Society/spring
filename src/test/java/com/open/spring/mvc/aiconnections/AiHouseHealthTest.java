package com.open.spring.mvc.aiconnections;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.open.spring.mvc.aiconnections.AiHouseHealth.Schedule;
import com.open.spring.mvc.aiconnections.AiHouseHealth.Trouble;
import static org.junit.jupiter.api.Assertions.*;

class AiHouseHealthTest {
    private static final Instant START = Instant.parse("2026-03-02T15:00:00Z");
    private AiHouseHealth health;

    @BeforeEach void setup() {
        health = new AiHouseHealth(Schedule.DEFAULT, Clock.fixed(START, ZoneOffset.UTC));
    }

    private void at(Instant now) {
        health.setClock(Clock.fixed(now, ZoneOffset.UTC));
    }

    private static List<Long> minutes(Trouble trouble, int strikes) {
        return IntStream.rangeClosed(1, strikes).mapToObj(n -> Schedule.DEFAULT.waitAfter(trouble, n).toMinutes()).toList();
    }

    @Test void waitsDoubleWithEachStrikeUpToFourHours() {
        assertEquals(List.of(10L, 20L, 40L, 80L, 160L, 240L, 240L), minutes(Trouble.UNREACHABLE, 7));
        assertEquals(List.of(60L, 120L, 240L, 240L), minutes(Trouble.NOT_RESPONDING, 4));
        assertEquals(List.of(10L, 20L, 40L), minutes(Trouble.NO_MODELS, 3));
    }

    @Test void aFailureTakesTheServerOutUntilItsCheckIsDue() {
        health.failed(health.period(), Trouble.NOT_RESPONDING);
        assertFalse(health.inService());
        assertEquals(START.plus(Duration.ofMinutes(60)), health.nextCheckAt());
        at(START.plus(Duration.ofMinutes(59)));
        assertTrue(health.dueCheck().isEmpty());
        at(START.plus(Duration.ofMinutes(60)));
        assertTrue(health.dueCheck().isPresent());
    }

    @Test void aServerThatPassesChecksButFailsRealWorkWaitsLongerEachTime() {
        health.failed(health.period(), Trouble.UNREACHABLE);
        Instant check = START.plus(Duration.ofMinutes(10));
        at(check);
        health.checkFailed(health.dueCheck().getAsLong(), Trouble.UNREACHABLE);
        assertEquals(check.plus(Duration.ofMinutes(20)), health.nextCheckAt());

        at(health.nextCheckAt());
        health.checkPassed(health.dueCheck().getAsLong());
        assertTrue(health.inService());
        assertEquals(2, health.snapshot().strikes());

        Instant timedOut = check.plus(Duration.ofMinutes(45));
        at(timedOut);
        health.failed(health.period(), Trouble.NOT_RESPONDING);
        assertEquals(timedOut.plus(Duration.ofMinutes(240)), health.nextCheckAt()); // 60 doubled twice.
    }

    @Test void aRealAnswerClearsTheStrikes() {
        health.failed(health.period(), Trouble.UNREACHABLE);
        at(START.plus(Duration.ofMinutes(10)));
        health.checkPassed(health.dueCheck().getAsLong());
        health.answered();
        assertEquals(0, health.snapshot().strikes());
        health.failed(health.period(), Trouble.UNREACHABLE);
        assertEquals(START.plus(Duration.ofMinutes(20)), health.nextCheckAt()); // A first wait again.
    }

    @Test void requestsFromAnEarlierPeriodAddNoStrikes() {
        long started = health.period();
        health.failed(started, Trouble.UNREACHABLE);
        health.failed(started, Trouble.NOT_RESPONDING); // Another request that was already running.
        assertEquals(Trouble.UNREACHABLE, health.trouble());
        assertEquals(1, health.snapshot().strikes());

        at(START.plus(Duration.ofMinutes(10)));
        health.checkPassed(health.dueCheck().getAsLong());
        health.failed(started, Trouble.NOT_RESPONDING); // Started before the check passed.
        assertTrue(health.inService());
        assertEquals(1, health.snapshot().strikes());
    }

    @Test void aCheckThatFinishesAfterAnAdminResetIsIgnored() {
        health.failed(health.period(), Trouble.UNREACHABLE);
        at(START.plus(Duration.ofMinutes(10)));
        long checking = health.dueCheck().getAsLong();
        health.reset();
        health.checkFailed(checking, Trouble.UNREACHABLE);
        assertTrue(health.inService());
        assertEquals(0, health.snapshot().strikes());
    }
}
