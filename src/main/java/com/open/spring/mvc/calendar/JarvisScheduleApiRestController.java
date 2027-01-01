package com.open.spring.mvc.calendar;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.system.SchoolClock;

/**
 * What the class is doing on one day, for Jarvis, the classroom voice assistant. Jarvis is a device with no account,
 * so it sends X-API-Key (JARVIS_API_KEY), the key Flask's /api/jarvis routes also ask a device for. Read only.
 */
@RestController
@RequestMapping("/api/jarvis")
public class JarvisScheduleApiRestController {

    private final CalendarEventService calendar;
    private final SchoolClock schoolClock;
    private final List<String> courses;
    private final byte[] deviceKey;

    public JarvisScheduleApiRestController(CalendarEventService calendar, SchoolClock schoolClock,
                                           @Value("${courses.class-groups}") List<String> courses,
                                           @Value("${jarvis.api-key}") String deviceKey) {
        this.calendar = calendar;
        this.schoolClock = schoolClock;
        this.courses = courses;
        this.deviceKey = deviceKey.trim().getBytes(StandardCharsets.UTF_8);
    }

    /** DTO for one day. breakName is empty on a school day. */
    public record DaySchedule(LocalDate date, String breakName, List<ClassEvent> events) {}

    /**
     * DTO for one event; course is empty when it is for everyone. Jarvis says these out loud, so the description,
     * which holds links and notes, stays here.
     */
    public record ClassEvent(String title, String course, String classPeriod, String groupName) {}

    /** GET /api/jarvis/schedule?date=2026-12-14 (today at the school when the date is left out). */
    @GetMapping("/schedule")
    public ResponseEntity<Object> schedule(@RequestHeader(name = "X-API-Key", defaultValue = "") String sentKey,
                                           @RequestParam(required = false) String date) {
        if (!isDeviceKey(sentKey)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Invalid or missing API key"));
        }
        LocalDate day;
        try {
            day = date == null ? schoolClock.today() : LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid date format. Use YYYY-MM-DD."));
        }
        List<CalendarEventEntity> classEvents = calendar.getClassEventsByDate(day);
        String breakName = classEvents.stream().filter(CalendarEventEntity::isBreak).map(e -> orEmpty(e.getTitle())).findFirst().orElse("");
        List<ClassEvent> events = classEvents.stream().filter(e -> !e.isBreak()).map(this::classEvent).toList();
        return ResponseEntity.ok(new DaySchedule(day, breakName, events));
    }

    private ClassEvent classEvent(CalendarEventEntity e) {
        return new ClassEvent(orEmpty(e.getTitle()), courseOf(e), orEmpty(e.getClassPeriod()), orEmpty(e.getGroupName()));
    }

    /** The period column also holds "Personal" and "0", which the calendar page and CalendarImportMsg save for no course. */
    private String courseOf(CalendarEventEntity e) {
        return courses.stream().filter(course -> course.equalsIgnoreCase(e.getPeriod())).findFirst().orElse("");
    }

    /** A server with no key set answers nobody. The comparison takes the same time wherever the keys differ. */
    private boolean isDeviceKey(String sentKey) {
        return deviceKey.length > 0 && MessageDigest.isEqual(deviceKey, sentKey.getBytes(StandardCharsets.UTF_8));
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
