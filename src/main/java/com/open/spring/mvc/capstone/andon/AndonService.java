package com.open.spring.mvc.capstone.andon;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.person.Person;

/**
 * The team pulse: each capstone team's light for today. A team's students (or staff) set it; the team and its
 * mentors read it; only staff read the reason and who set it, say "On my way" and list the history. A light set on
 * an earlier school day (calls.school-timezone) is off, so every day starts with no lights.
 */
@Service
public class AndonService {

    static final int REASON_MAX = 200;
    static final int HISTORY_MAX = 1000;
    /** More teams than this on one classroom TV would not be legible from a seat. */
    static final int TV_MAX = 24;

    private final AndonRepository lights;
    private final CapstoneTeams teams;
    private final AndonProperties settings;
    private final CallsProperties calls;
    private final Clock clock;

    @Autowired
    public AndonService(AndonRepository lights, CapstoneTeams teams, AndonProperties settings, CallsProperties calls) {
        this(lights, teams, settings, calls, Clock.systemUTC());
    }

    public AndonService(AndonRepository lights, CapstoneTeams teams, AndonProperties settings, CallsProperties calls,
            Clock clock) {
        this.lights = lights;
        this.teams = teams;
        this.settings = settings;
        this.calls = calls;
        this.clock = clock;
    }

    /** PUT: sets the team's light. The same colour and reason again adds nothing and keeps the teacher's answer. */
    public Map<String, Object> set(Person person, long groupId, String color, String reason) {
        Groups team = team(groupId);
        if (!teams.canWrite(person, team)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ON_TEAM");
        }
        AndonColor light = AndonColor.parse(color);
        String words = light == AndonColor.GREEN || reason == null || reason.isBlank() ? null : reason.trim();
        if (words != null && words.length() > REASON_MAX) {
            throw new CallException(HttpStatus.BAD_REQUEST, "REASON_TOO_LONG");
        }
        Instant now = clock.instant();
        AndonLight current = today(groupId, now);
        if (current == null || current.color() != light || !Objects.equals(current.reason(), words)) {
            lights.deleteBefore(now.minus(Duration.ofDays(settings.getHistoryDays())));
            lights.insert(groupId, light, words, person, now);
            current = today(groupId, now);
        }
        return describe(team, current, person);
    }

    /**
     * GET: today's lights. With group, that team (its members, mentors and staff); with course, the teams of that
     * course this person may read; with neither, all of them (every team for staff, otherwise their own).
     */
    public Map<String, Object> read(Person person, String course, Long groupId) {
        Instant now = clock.instant();
        List<Groups> shown;
        String courseName = null;
        if (groupId != null) {
            Groups team = team(groupId);
            if (!teams.canRead(person, team)) {
                throw new CallException(HttpStatus.FORBIDDEN, "NOT_ON_TEAM");
            }
            shown = List.of(team);
        } else if (course != null && !course.isBlank()) {
            courseName = teams.course(course).orElse(null);
            Set<Long> inCourse = courseName == null ? Set.of() : ids(teams.ofCourse(courseName));
            shown = teams.of(person).stream().filter(team -> inCourse.contains(team.getId())).toList();
        } else {
            shown = teams.of(person);
        }
        Map<Long, AndonLight> today = lights.latestSince(ids(shown), startOfDay(now));
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("serverTime", now.toString());
        answer.put("refreshSeconds", settings.getWallRefreshSeconds());
        answer.put("course", courseName);
        answer.put("canAcknowledge", CallRoles.isStaff(person));
        answer.put("teams", shown.stream().map(team -> describe(team, today.get(team.getId()), person)).toList());
        return answer;
    }

    /** POST: the teacher's "On my way" on today's yellow or red light. Saying it twice changes nothing. */
    public Map<String, Object> acknowledge(Person person, long groupId) {
        CallRoles.requireStaff(person);
        Groups team = team(groupId);
        Instant now = clock.instant();
        AndonLight current = today(groupId, now);
        if (current == null || current.color() == AndonColor.GREEN) {
            throw new CallException(HttpStatus.CONFLICT, "NOTHING_TO_ACKNOWLEDGE");
        }
        if (!current.acknowledged()) {
            lights.acknowledge(current.id(), person, now);
            current = today(groupId, now);
        }
        return describe(team, current, person);
    }

    /**
     * GET history (staff): every light set since from (an instant, or a date as the start of that school day;
     * the whole history by default), for one course's teams or all of them, newest first.
     */
    public Map<String, Object> history(Person person, String course, String from) {
        CallRoles.requireStaff(person);
        Instant now = clock.instant();
        Instant since = from(from, now);
        List<Groups> shown = course == null || course.isBlank() ? teams.all()
                : teams.course(course).map(teams::ofCourse).orElse(List.of());
        Map<Long, String> names = shown.stream().collect(Collectors.toMap(Groups::getId, Groups::getName));
        List<Map<String, Object>> entries = lights.since(names.keySet(), since, HISTORY_MAX).stream().map(light -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("groupId", light.groupId());
            entry.put("team", names.get(light.groupId()));
            entry.put("color", light.color().name());
            entry.put("reason", light.reason());
            entry.put("setBy", light.setByName());
            entry.put("setAt", light.setAt().toString());
            entry.put("acknowledgedBy", light.acknowledgedByName());
            entry.put("acknowledgedAt", light.acknowledged() ? light.acknowledgedAt().toString() : null);
            return entry;
        }).toList();
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("serverTime", now.toString());
        answer.put("from", since.toString());
        answer.put("entries", entries);
        return answer;
    }

    /**
     * A classroom TV's teams (course rooms only): each team's name, colour (null while it set none today) and
     * whether a teacher is on the way. Absent until a team of the course sets a light today. Never a reason or a
     * person's name: anyone in the room reads the TV.
     */
    public Optional<Object> feedFor(String course, Instant now) {
        Optional<String> courseName = teams.course(course);
        if (courseName.isEmpty()) {
            return Optional.empty();
        }
        List<Groups> shown = teams.ofCourse(courseName.get()).stream().limit(TV_MAX).toList();
        Map<Long, AndonLight> today = lights.latestSince(ids(shown), startOfDay(now));
        if (today.isEmpty()) {
            return Optional.empty();
        }
        List<Map<String, Object>> rows = shown.stream().map(team -> {
            AndonLight light = today.get(team.getId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("team", team.getName());
            row.put("color", light == null ? null : light.color().name());
            row.put("acknowledged", light != null && light.acknowledged());
            return row;
        }).toList();
        return Optional.of(Map.of("teams", rows));
    }

    private Groups team(long groupId) {
        return teams.team(groupId).orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "TEAM_NOT_FOUND"));
    }

    private AndonLight today(long groupId, Instant now) {
        return lights.latestSince(List.of(groupId), startOfDay(now)).get(groupId);
    }

    private Instant startOfDay(Instant now) {
        ZoneId zone = calls.schoolZone();
        return now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant();
    }

    private Instant from(String from, Instant now) {
        if (from == null || from.isBlank()) {
            return now.minus(Duration.ofDays(settings.getHistoryDays()));
        }
        String value = from.trim();
        try {
            return value.length() == 10 ? LocalDate.parse(value).atStartOfDay(calls.schoolZone()).toInstant() : Instant.parse(value);
        } catch (DateTimeParseException e) {
            throw new CallException(HttpStatus.BAD_REQUEST, "INVALID_FROM");
        }
    }

    // A team's light as this person may see it: the reason and who set it are for staff only.
    private Map<String, Object> describe(Groups team, AndonLight light, Person viewer) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("groupId", team.getId());
        out.put("team", team.getName());
        out.put("color", light == null ? null : light.color().name());
        out.put("setAt", light == null ? null : light.setAt().toString());
        out.put("acknowledged", light != null && light.acknowledged());
        out.put("acknowledgedBy", light != null && light.acknowledged() ? light.acknowledgedByName() : null);
        out.put("acknowledgedAt", light != null && light.acknowledged() ? light.acknowledgedAt().toString() : null);
        out.put("canSet", teams.canWrite(viewer, team));
        if (CallRoles.isStaff(viewer)) {
            out.put("reason", light == null ? null : light.reason());
            out.put("setBy", light == null ? null : light.setByName());
        }
        return out;
    }

    private static Set<Long> ids(List<Groups> groups) {
        return groups.stream().map(Groups::getId).collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
