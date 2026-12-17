package com.open.spring.mvc.calendar;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calendar.CalendarVisibilityProperties.TeamEventAudience;
import com.open.spring.mvc.groups.ClassGroupMembershipService;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;

/**
 * The team rule of who sees a calendar event (calendar.team-events-visible-to). Under MEMBERS, an event
 * whose groupName is a team (a group named exactly so, spaces around the name ignored, that isn't a class
 * group) shows only to the team's members, teachers and admins; nobody signed in sees no team's events.
 * Class events, events with no group, a groupName no group has (a label such as "CS Pathway") and personal
 * events (an individual set, which keep their own rule) are left alone. Under SIGNED_IN it changes nothing.
 * CalendarEventService.visibleTo applies it on every read of /api/calendar that returns events.
 */
@Component
public class CalendarTeamVisibility {

    private static final Set<String> SEES_EVERY_TEAM = Set.of("ROLE_TEACHER", "ROLE_ADMIN");

    private final CalendarVisibilityProperties properties;
    private final ClassGroupMembershipService classGroups;
    private final GroupsJpaRepository groups;
    private final PersonJpaRepository people;

    public CalendarTeamVisibility(CalendarVisibilityProperties properties, ClassGroupMembershipService classGroups,
            GroupsJpaRepository groups, PersonJpaRepository people) {
        this.properties = properties;
        this.classGroups = classGroups;
        this.groups = groups;
        this.people = people;
    }

    /** The events the person with this uid (null when nobody is signed in) may see by the team rule. */
    public List<CalendarEventEntity> visibleTo(List<CalendarEventEntity> events, String uid) {
        if (properties.getTeamEventsVisibleTo() == TeamEventAudience.SIGNED_IN) {
            return events;
        }
        Person viewer = uid == null || uid.isBlank() ? null : people.findByUid(uid);
        if (viewer != null && SEES_EVERY_TEAM.stream().anyMatch(viewer::hasRole)) {
            return events;
        }
        Set<String> mine = viewer == null ? Set.of() : groups.findGroupsByPersonId(viewer.getId()).stream()
                .map(Groups::getName)
                .map(CalendarTeamVisibility::key)
                .collect(Collectors.toSet());
        Map<String, Boolean> teams = new HashMap<>();
        return events.stream()
                .filter(event -> !isTeamEvent(event, teams) || mine.contains(key(event.getGroupName())))
                .toList();
    }

    // A team's event: no individual, and a groupName that names a group other than a class group.
    private boolean isTeamEvent(CalendarEventEntity event, Map<String, Boolean> teams) {
        String name = event.getGroupName() == null ? "" : event.getGroupName().trim();
        boolean personal = event.getIndividual() != null && !event.getIndividual().isBlank();
        if (personal || name.isEmpty() || classGroups.isClassGroup(name)) {
            return false;
        }
        return teams.computeIfAbsent(name, found -> groups.findByName(found).isPresent());
    }

    private static String key(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }
}
