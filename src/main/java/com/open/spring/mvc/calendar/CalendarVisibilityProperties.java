package com.open.spring.mvc.calendar;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Data;

/**
 * Who sees a team's calendar events (calendar.team-events-visible-to in application.properties). A team
 * event is one whose groupName is a group that isn't a class group (courses.class-groups). SIGNED_IN, the
 * default, keeps today's calendar, where everyone signed in sees every event; MEMBERS shows a team's events
 * only to its members, teachers and admins (Mort's question 5; docs/calendar-team-visibility.md).
 */
@Component
@ConfigurationProperties(prefix = "calendar")
@Data
public class CalendarVisibilityProperties {

    /** Who may see a team's events. */
    public enum TeamEventAudience { SIGNED_IN, MEMBERS }

    private TeamEventAudience teamEventsVisibleTo = TeamEventAudience.SIGNED_IN;
}
