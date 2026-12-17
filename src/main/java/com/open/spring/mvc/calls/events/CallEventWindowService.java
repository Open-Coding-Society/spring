package com.open.spring.mvc.calls.events;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallDecision;
import com.open.spring.mvc.calls.CallDecision.Outcome;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallPolicy;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.person.Person;

/**
 * An event's times on its room (docs/calls-events.md). A moderator's visit to an event page saves the event's
 * window on its room, one per event page; anyone allowed in the room reads the windows that haven't ended
 * (the lobby's "This room is for ..." line). With calls.events.enforce-windows on, check() refuses students
 * and mentors on a window's day outside every window of that day, from calls.events.window-lead-minutes
 * before its start to its end (OUTSIDE_WINDOW); teachers and admins are never refused, and every other day,
 * like every room without windows, is left as it was. Refusals: 403 NOT_A_MODERATOR or NOT_A_MEMBER,
 * 400 BAD_WINDOW, 404 CALL_NOT_FOUND or WINDOW_NOT_FOUND.
 */
@Service
public class CallEventWindowService {

    public static final String OUTSIDE_WINDOW = "OUTSIDE_WINDOW";
    public static final String BAD_WINDOW = "BAD_WINDOW";
    public static final String WINDOW_NOT_FOUND = "WINDOW_NOT_FOUND";
    static final String NOT_A_MODERATOR = "NOT_A_MODERATOR";

    // An event page's permalink, as Pages' Events system makes them.
    private static final Pattern EVENT_PAGE = Pattern.compile("/events/[a-z0-9]+(?:-[a-z0-9]+)*/");
    private static final int MAX_TITLE = 200;
    private static final int MAX_ZONE = 64;
    private static final Duration LONGEST = Duration.ofHours(24);
    private static final Duration KEPT_AFTER_END = Duration.ofDays(30);

    /** What the event page sends: its permalink, title, start and end (ISO instants) and time zone. */
    public record WindowRequest(String sourceKey, String title, String startsAt, String endsAt, String timezone) {}

    /** A window as the pages read it; opensAt is when the room lets students in, the lead before the start. */
    public record WindowView(long id, String sourceKey, String title, String startsAt, String opensAt, String endsAt,
            String timezone) {}

    private record Window(String sourceKey, String title, Instant startsAt, Instant endsAt, String timezone) {}

    private final CallRoomService rooms;
    private final CallEventWindowJpaRepository windows;
    private final CallPolicySettings policy;
    private final CallEventsProperties properties;
    private final Clock clock;

    @Autowired
    public CallEventWindowService(CallRoomService rooms, CallEventWindowJpaRepository windows, CallPolicySettings policy,
            CallEventsProperties properties) {
        this(rooms, windows, policy, properties, Clock.systemUTC());
    }

    public CallEventWindowService(CallRoomService rooms, CallEventWindowJpaRepository windows, CallPolicySettings policy,
            CallEventsProperties properties, Clock clock) {
        this.rooms = rooms;
        this.windows = windows;
        this.policy = policy;
        this.properties = properties;
        this.clock = clock;
    }

    /** Saves an event's window on a room (a moderator), or moves the times of the one it saved before. */
    public WindowView save(Person person, long roomId, WindowRequest body) {
        requireModerator(person);
        CallRoomEntity room = rooms.find(person, roomId);
        Instant now = clock.instant();
        Window valid = validate(body, now);
        windows.deleteByCallRoomIdAndEndsAtBefore(room.getId(), now.minus(KEPT_AFTER_END));
        CallEventWindowEntity row = windows.findByCallRoomIdAndSourceKey(room.getId(), valid.sourceKey())
                .orElseGet(CallEventWindowEntity::new);
        row.setCallRoomId(room.getId());
        row.setSourceKey(valid.sourceKey());
        row.setTitle(valid.title());
        row.setStartsAt(valid.startsAt());
        row.setEndsAt(valid.endsAt());
        row.setTimezone(valid.timezone());
        row.setCreatedByUid(person.getUid());
        row.setUpdatedAt(now);
        return view(windows.save(row));
    }

    /** The room's windows that haven't ended, by start, for anyone allowed in the room. */
    public List<WindowView> list(Person person, long roomId) {
        CallRoomEntity room = rooms.find(person, roomId);
        Instant now = clock.instant();
        return windows.findByCallRoomIdOrderByStartsAtAsc(room.getId()).stream()
                .filter(window -> window.getEndsAt().isAfter(now))
                .map(this::view)
                .toList();
    }

    /** Deletes one of the room's windows (a moderator). */
    public void delete(Person person, long roomId, long windowId) {
        requireModerator(person);
        CallRoomEntity room = rooms.find(person, roomId);
        CallEventWindowEntity row = windows.findByIdAndCallRoomId(windowId, room.getId())
                .orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, WINDOW_NOT_FOUND));
        windows.delete(row);
    }

    /** The join rule's answer (CallEventWindowRule): OUTSIDE_WINDOW, or nothing to say. */
    public Optional<CallDecision> check(CallRoomEntity room, CallParticipant joining) {
        if (!properties.isEnforceWindows() || room.getId() == null || CallPolicy.isSupervisor(policy, joining)) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        List<CallEventWindowEntity> today = windows.findByCallRoomIdOrderByStartsAtAsc(room.getId()).stream()
                .filter(window -> onItsDay(window, now))
                .toList();
        if (today.isEmpty() || today.stream().anyMatch(window -> isOpen(window, now))) {
            return Optional.empty();
        }
        return Optional.of(CallDecision.refused(Outcome.DENY, OUTSIDE_WINDOW));
    }

    private boolean isOpen(CallEventWindowEntity window, Instant now) {
        return !now.isBefore(opensAt(window)) && now.isBefore(window.getEndsAt());
    }

    // Whether now falls on a day the window touches, in the event's own time zone.
    private static boolean onItsDay(CallEventWindowEntity window, Instant now) {
        ZoneId zone = zone(window.getTimezone()).orElse(ZoneId.of("UTC"));
        LocalDate today = now.atZone(zone).toLocalDate();
        return !today.isBefore(window.getStartsAt().atZone(zone).toLocalDate())
                && !today.isAfter(window.getEndsAt().atZone(zone).toLocalDate());
    }

    private Instant opensAt(CallEventWindowEntity window) {
        return window.getStartsAt().minus(Duration.ofMinutes(properties.getWindowLeadMinutes()));
    }

    private WindowView view(CallEventWindowEntity window) {
        return new WindowView(window.getId(), window.getSourceKey(), window.getTitle(), window.getStartsAt().toString(),
                opensAt(window).toString(), window.getEndsAt().toString(), window.getTimezone());
    }

    private void requireModerator(Person person) {
        if (policy.getModeratorRoles().stream().noneMatch(person::hasRole)) {
            throw new CallException(HttpStatus.FORBIDDEN, NOT_A_MODERATOR);
        }
    }

    // An event page's times: its permalink, a title, an end after the start no more than a day later and not
    // already past, and a real time zone. Anything else is 400 BAD_WINDOW.
    private static Window validate(WindowRequest body, Instant now) {
        if (body == null || body.sourceKey() == null || !EVENT_PAGE.matcher(body.sourceKey()).matches()) {
            throw bad();
        }
        String title = body.title() == null ? "" : body.title().strip();
        if (title.isEmpty() || title.length() > MAX_TITLE) {
            throw bad();
        }
        Instant startsAt = instant(body.startsAt());
        Instant endsAt = instant(body.endsAt());
        if (!endsAt.isAfter(startsAt) || Duration.between(startsAt, endsAt).compareTo(LONGEST) > 0 || !endsAt.isAfter(now)) {
            throw bad();
        }
        String timezone = body.timezone() == null ? "" : body.timezone().strip();
        if (timezone.length() > MAX_ZONE || zone(timezone).isEmpty()) {
            throw bad();
        }
        return new Window(body.sourceKey(), title, startsAt, endsAt, timezone);
    }

    private static Instant instant(String value) {
        try {
            return Instant.parse(value == null ? "" : value);
        } catch (DateTimeException e) {
            throw bad();
        }
    }

    private static Optional<ZoneId> zone(String name) {
        try {
            return name == null || name.isEmpty() ? Optional.empty() : Optional.of(ZoneId.of(name));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    private static CallException bad() {
        return new CallException(HttpStatus.BAD_REQUEST, BAD_WINDOW);
    }
}
