package com.open.spring.mvc.calls.hours;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;

/**
 * The rules of the mentor hours ledger: a mentor reads their own hours and approved log, a teacher or
 * admin reads every hour and decides each pending one once (approved minutes never more than the minutes
 * measured, a rejection always with a note). Refusals are CallExceptions, answered as {"reason": ...}.
 */
@Service
public class MentorHoursService {

    static final int MAX_NOTE = 500;

    private final MentorHoursStore store;
    private final PersonJpaRepository people;
    private final CallsProperties calls;
    private final Clock clock;

    @Autowired
    public MentorHoursService(MentorHoursStore store, PersonJpaRepository people, CallsProperties calls) {
        this(store, people, calls, Clock.systemUTC());
    }

    public MentorHoursService(MentorHoursStore store, PersonJpaRepository people, CallsProperties calls, Clock clock) {
        this.store = store;
        this.people = people;
        this.calls = calls;
        this.clock = clock;
    }

    /** GET /mine: the signed-in mentor's hours, newest first, with their totals. */
    public Map<String, Object> mine(Person mentor) {
        CallRoles.requireMentor(mentor);
        List<MentorHour> hours = store.find(mentor.getUid(), null);
        return Map.of("hours", views(hours), "totals", totals(hours));
    }

    /** GET ?status=: every mentor's hours for staff, in one status or all. */
    public Map<String, Object> queue(Person staff, String status) {
        CallRoles.requireStaff(staff);
        return Map.of("hours", views(store.find(null, status(status))));
    }

    /** POST /{id}/approve: counts a pending hour for the minutes given, or all the minutes measured. */
    public Map<String, Object> approve(Person staff, long id, Integer minutes, String note) {
        CallRoles.requireStaff(staff);
        MentorHour hour = pending(id);
        int approved = minutes == null ? hour.supervisedMinutes() : minutes;
        if (approved < 1 || approved > hour.supervisedMinutes()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "BAD_MINUTES");
        }
        return decide(staff, hour, MentorHour.Status.APPROVED, approved, note(note));
    }

    /** POST /{id}/reject: turns a pending hour down, saying why. */
    public Map<String, Object> reject(Person staff, long id, String note) {
        CallRoles.requireStaff(staff);
        MentorHour hour = pending(id);
        String why = note(note);
        if (why == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, "NOTE_REQUIRED");
        }
        return decide(staff, hour, MentorHour.Status.REJECTED, null, why);
    }

    /** GET /log?uid=: a mentor's approved hours, for staff or for that mentor alone (the printable log). */
    public Map<String, Object> log(Person viewer, String uid) {
        String whose = uid == null || uid.isBlank() ? viewer.getUid() : uid.trim();
        if (!CallRoles.isStaff(viewer)) {
            CallRoles.requireMentor(viewer);
            if (!whose.equals(viewer.getUid())) {
                throw new CallException(HttpStatus.FORBIDDEN, "NOT_YOURS");
            }
        }
        Person mentor = people.findByUid(whose);
        if (mentor == null) {
            throw new CallException(HttpStatus.NOT_FOUND, "PERSON_NOT_FOUND");
        }
        List<MentorHour> approved = store.find(whose, MentorHour.Status.APPROVED);
        return Map.of("mentor", person(mentor.getUid(), mentor.getName()), "hours", views(approved),
                "totals", Map.of("approvedMinutes", approved.stream().mapToInt(MentorHour::countedMinutes).sum()));
    }

    private MentorHour pending(long id) {
        MentorHour hour = store.byId(id).orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "HOURS_NOT_FOUND"));
        if (hour.status() != MentorHour.Status.PENDING) {
            throw new CallException(HttpStatus.CONFLICT, "NOT_PENDING");
        }
        return hour;
    }

    private Map<String, Object> decide(Person staff, MentorHour hour, MentorHour.Status status, Integer minutes, String note) {
        if (!store.decide(hour.id(), status, minutes, note, staff.getUid(), staff.getName(), clock.instant())) {
            throw new CallException(HttpStatus.CONFLICT, "NOT_PENDING");
        }
        return view(store.byId(hour.id()).orElseThrow());
    }

    private static String note(String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        String trimmed = note.trim();
        if (trimmed.length() > MAX_NOTE) {
            throw new CallException(HttpStatus.BAD_REQUEST, "NOTE_TOO_LONG");
        }
        return trimmed;
    }

    private static MentorHour.Status status(String status) {
        if (status == null || status.isBlank() || "all".equalsIgnoreCase(status)) {
            return null;
        }
        try {
            return MentorHour.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new CallException(HttpStatus.BAD_REQUEST, "BAD_STATUS");
        }
    }

    private Map<String, Object> totals(List<MentorHour> hours) {
        YearMonth thisMonth = YearMonth.now(clock.withZone(calls.schoolZone()));
        int pending = hours.stream().filter(hour -> hour.status() == MentorHour.Status.PENDING)
                .mapToInt(MentorHour::supervisedMinutes).sum();
        int approved = hours.stream().mapToInt(MentorHour::countedMinutes).sum();
        int month = hours.stream()
                .filter(hour -> YearMonth.from(hour.startedAt().atZone(calls.schoolZone())).equals(thisMonth))
                .mapToInt(MentorHour::countedMinutes).sum();
        return Map.of("pendingMinutes", pending, "approvedMinutes", approved, "monthApprovedMinutes", month);
    }

    private static List<Map<String, Object>> views(List<MentorHour> hours) {
        return hours.stream().map(MentorHoursService::view).toList();
    }

    static Map<String, Object> view(MentorHour hour) {
        Map<String, Object> room = new LinkedHashMap<>();
        room.put("id", hour.callRoomId());
        room.put("type", hour.contextType());
        room.put("key", hour.contextKey());
        room.put("title", hour.roomTitle());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", hour.id());
        view.put("mentor", person(hour.mentorUid(), hour.mentorName()));
        view.put("room", room);
        view.put("startedAt", iso(hour.startedAt()));
        view.put("endedAt", iso(hour.endedAt()));
        view.put("supervisedMinutes", hour.supervisedMinutes());
        view.put("approvedMinutes", hour.approvedMinutes());
        view.put("status", hour.status().name().toLowerCase(Locale.ROOT));
        view.put("note", hour.note());
        view.put("decidedBy", hour.decidedByUid() == null ? null : person(hour.decidedByUid(), hour.decidedByName()));
        view.put("decidedAt", iso(hour.decidedAt()));
        return view;
    }

    private static Map<String, Object> person(String uid, String name) {
        Map<String, Object> person = new LinkedHashMap<>();
        person.put("uid", uid);
        person.put("name", name);
        return person;
    }

    private static String iso(Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
