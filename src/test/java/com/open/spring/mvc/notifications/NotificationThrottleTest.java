package com.open.spring.mvc.notifications;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

/** A burst of messages is one alert, and nobody gets more than the hourly cap. */
class NotificationThrottleTest {

    private static final Instant NOON = Instant.parse("2026-11-29T12:00:00Z");
    private static final Duration FIVE_MINUTES = Duration.ofMinutes(5);

    @Test
    void oneAlertPerConversationPerCooldown() {
        NotificationThrottle throttle = new NotificationThrottle(20);
        assertTrue(throttle.allow(1L, "email", "dm-9", FIVE_MINUTES, NOON));
        assertFalse(throttle.allow(1L, "email", "dm-9", FIVE_MINUTES, NOON.plusSeconds(60)));
        assertTrue(throttle.allow(1L, "email", "dm-9", FIVE_MINUTES, NOON.plus(FIVE_MINUTES)));
    }

    @Test
    void channelsPeopleAndConversationsAreCountedApart() {
        NotificationThrottle throttle = new NotificationThrottle(20);
        assertTrue(throttle.allow(1L, "email", "dm-9", FIVE_MINUTES, NOON));
        assertTrue(throttle.allow(1L, "sms", "dm-9", FIVE_MINUTES, NOON));
        assertTrue(throttle.allow(2L, "email", "dm-9", FIVE_MINUTES, NOON));
        assertTrue(throttle.allow(1L, "email", "group-3", FIVE_MINUTES, NOON));
    }

    @Test
    void theHourlyCapCoversEveryConversation() {
        NotificationThrottle throttle = new NotificationThrottle(3);
        for (int i = 0; i < 3; i++) {
            assertTrue(throttle.allow(1L, "sms", "dm-" + i, FIVE_MINUTES, NOON.plusSeconds(i)));
        }
        assertFalse(throttle.allow(1L, "sms", "dm-99", FIVE_MINUTES, NOON.plusSeconds(10)));
        assertTrue(throttle.allow(1L, "sms", "dm-99", FIVE_MINUTES, NOON.plus(Duration.ofMinutes(61))));
    }
}
