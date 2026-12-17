package com.open.spring.mvc.calls.pairing;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * How long a TV stays paired: until the night's clean-up at 03:30 school time (calls.school-timezone),
 * and never longer than calls.display.claim-hours, itself at most 12. Worked out in school time only,
 * so the server's own time zone changes nothing.
 */
public final class PairingHours {

    /** When the night's clean-up runs, in school time; CallDisplayClaimService.purge is scheduled for it. */
    public static final LocalTime CLEAN_UP = LocalTime.of(3, 30);
    public static final int MAX_HOURS = 12;

    private PairingHours() {
    }

    /** The first clean-up after now. */
    public static Instant nextCleanUp(Instant now, ZoneId school) {
        ZonedDateTime local = now.atZone(school);
        Instant today = local.toLocalDate().atTime(CLEAN_UP).atZone(school).toInstant();
        if (today.isAfter(now)) {
            return today;
        }
        return local.toLocalDate().plusDays(1).atTime(CLEAN_UP).atZone(school).toInstant();
    }

    /** When a pairing made now ends. */
    public static Instant until(Instant now, int claimHours, ZoneId school) {
        int hours = Math.max(1, Math.min(MAX_HOURS, claimHours));
        Instant cap = now.plus(Duration.ofHours(hours));
        Instant cleanUp = nextCleanUp(now, school);
        return cap.isBefore(cleanUp) ? cap : cleanUp;
    }
}
