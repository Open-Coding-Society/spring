package com.open.spring.mvc.calls.pairing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.TimeZone;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

/**
 * How long a TV stays paired: until the night's clean-up at 03:30 school time, and never more than
 * calls.display.claim-hours (at most 12), whatever time zone the server runs in.
 */
class CallDisplayClaimHoursTest {

    private static final ZoneId SCHOOL = ZoneId.of("America/Los_Angeles");

    private static Instant school(String localDateTime) {
        return ZonedDateTime.of(java.time.LocalDateTime.parse(localDateTime), SCHOOL).toInstant();
    }

    @Test
    void aMorningPairingLastsTwelveHours() {
        assertEquals(school("2026-12-16T20:00"), PairingHours.until(school("2026-12-16T08:00"), 12, SCHOOL));
    }

    @Test
    void anEveningPairingEndsAtTheNightsCleanUp() {
        assertEquals(school("2026-12-17T03:30"), PairingHours.until(school("2026-12-16T22:00"), 12, SCHOOL));
        assertEquals(school("2026-12-16T03:30"), PairingHours.until(school("2026-12-16T01:00"), 12, SCHOOL));
    }

    @Test
    void aShorterSettingIsHonouredAndALongerOneIsCappedAtTwelve() {
        assertEquals(school("2026-12-16T12:00"), PairingHours.until(school("2026-12-16T08:00"), 4, SCHOOL));
        assertEquals(school("2026-12-16T20:00"), PairingHours.until(school("2026-12-16T08:00"), 48, SCHOOL));
    }

    @Test
    void theServersOwnTimeZoneChangesNothing() {
        TimeZone before = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            Instant inUtc = PairingHours.until(school("2026-12-16T22:00"), 12, SCHOOL);
            TimeZone.setDefault(TimeZone.getTimeZone(SCHOOL));
            Instant inSchoolTime = PairingHours.until(school("2026-12-16T22:00"), 12, SCHOOL);
            assertEquals(inUtc, inSchoolTime);
            assertEquals(school("2026-12-17T03:30"), inUtc);
        } finally {
            TimeZone.setDefault(before);
        }
    }

    @Test
    void theCleanUpRunsAt0330SchoolTimeWithTheServerInUtcOrInSchoolTime() throws Exception {
        Method purge = CallDisplayClaimService.class.getMethod("purge");
        Scheduled scheduled = purge.getAnnotation(Scheduled.class);
        String zone = new MockEnvironment().resolvePlaceholders(scheduled.zone());
        assertEquals("America/Los_Angeles", zone, "calls.school-timezone, defaulting to the school's");
        MockEnvironment configured = new MockEnvironment().withProperty("calls.school-timezone", "America/New_York");
        assertEquals("America/New_York", configured.resolvePlaceholders(scheduled.zone()));

        TimeZone before = TimeZone.getDefault();
        try {
            for (String server : new String[] {"UTC", "America/Los_Angeles"}) {
                TimeZone.setDefault(TimeZone.getTimeZone(server));
                ZonedDateTime next = CronExpression.parse(scheduled.cron())
                        .next(ZonedDateTime.ofInstant(school("2026-12-16T22:00"), ZoneId.of(zone)));
                assertEquals(school("2026-12-17T03:30"), next.toInstant(), "server in " + server);
            }
        } finally {
            TimeZone.setDefault(before);
        }
    }

    @Test
    void everyPairingIsOverByTheNextCleanUpAndWithinTwelveHours() {
        for (int minutes = 0; minutes < 24 * 60; minutes += 15) {
            Instant paired = school("2026-12-16T00:00").plusSeconds(minutes * 60L);
            Instant until = PairingHours.until(paired, 12, SCHOOL);
            assertTrue(!until.isAfter(PairingHours.nextCleanUp(paired, SCHOOL)), "paired at minute " + minutes);
            assertTrue(!until.isAfter(paired.plusSeconds(12 * 3600L)), "paired at minute " + minutes);
            assertTrue(until.isAfter(paired), "paired at minute " + minutes);
        }
        assertEquals(school("2026-12-17T03:30"), PairingHours.nextCleanUp(school("2026-12-16T03:30"), SCHOOL),
                "a pairing made at the clean-up lasts until the next one");
    }
}
