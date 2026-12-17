package com.open.spring.mvc.calls.events;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * An event's room (calls.events.* in application.properties; docs/calls-events.md). An event page saves its
 * times on its room as a window; with enforce-windows on, students and mentors get into that room on the
 * event's day only from window-lead-minutes before a window's start to its end (teachers always). Off, the
 * default, the windows only say on the page, the lobby and the TV when the room is for the event.
 */
@Component
@ConfigurationProperties(prefix = "calls.events")
@Validated
@Data
public class CallEventsProperties {

    /** Where an event's times come from (Mort's question 6); Flask's Event Service can be added later. */
    public enum TimeSource { FRONT_MATTER }

    /** How long before a window's start its room opens. Keep it the same as the pages' room open_minutes (10). */
    @Min(0)
    @Max(120)
    private int windowLeadMinutes = 10;

    /** Whether a room with a window today refuses students and mentors outside it (OUTSIDE_WINDOW). */
    private boolean enforceWindows = false;

    private TimeSource timeSource = TimeSource.FRONT_MATTER;
}
