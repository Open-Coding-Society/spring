package com.open.spring.mvc.calls.broadcast;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.broadcast.CallBroadcast.Card;
import com.open.spring.mvc.calls.broadcast.CallBroadcast.Kind;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.groups.CourseGroupProperties;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.person.Person;

/**
 * The student TV station: a member of a group with a room proposes a segment (a card, or their screen
 * on Galène) for the school's TVs or their classes' TVs, and nothing goes out until a teacher approves
 * it, with releases on file when a screen is in it. An approved segment is a broadcast under the
 * student band (CallBroadcastService), on the screens whose channels take it (CallBroadcastChannels).
 * Requests live in memory, like broadcasts.
 */
@Service
public class CallBroadcastRequests {

    /** Which screens a segment asks for: every school screen that takes school segments, or the requester's classes'. */
    public enum Target {
        SCHOOL, COURSE
    }

    public enum Status {
        WAITING, APPROVED, LIVE, DECLINED, CANCELLED, ENDED
    }

    /** POST /api/calls/broadcasts/requests. */
    public record Ask(Long groupId, String kind, String title, Card card, Integer minutes, String screens) {}

    /** POST /requests/{id}/approve. */
    public record Approval(Boolean releasesOnFile) {}

    /** A request as its student and the teachers see it. */
    public record View(String id, String kind, String title, Card card, int minutes, String screens, String state,
            long groupId, String group, String requester, List<String> courses, Instant createdAt, String broadcastId,
            Instant startsAt) {}

    public record Answer(Instant serverTime, View request, CallBroadcastService.View broadcast) {}

    public record Listing(Instant serverTime, List<View> requests) {}

    private static final int KEEP_AT_MOST = 200;
    private static final Duration KEEP_FOR = Duration.ofDays(1);

    private static final class Request {
        String id;
        Kind kind;
        String title;
        Card card;
        int minutes;
        Target target;
        long groupId;
        String groupName;
        String requesterUid;
        String requesterName;
        List<String> courses;
        Instant createdAt;
        Status status = Status.WAITING;
        String broadcastId;
        Instant startsAt;
    }

    private final CallBroadcastSettings settings;
    private final CallBroadcastService broadcasts;
    private final CallBroadcastScreens screens;
    private final GroupsJpaRepository groups;
    private final CourseGroupProperties courses;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Request> requests = new LinkedHashMap<>();

    @Autowired
    public CallBroadcastRequests(CallBroadcastSettings settings, CallBroadcastService broadcasts, CallBroadcastScreens screens,
            GroupsJpaRepository groups, CourseGroupProperties courses) {
        this(settings, broadcasts, screens, groups, courses, Clock.systemUTC());
    }

    public CallBroadcastRequests(CallBroadcastSettings settings, CallBroadcastService broadcasts, CallBroadcastScreens screens,
            GroupsJpaRepository groups, CourseGroupProperties courses, Clock clock) {
        this.settings = settings;
        this.broadcasts = broadcasts;
        this.screens = screens;
        this.groups = groups;
        this.courses = courses;
        this.clock = clock;
    }

    /** A student's proposal; it replaces any of theirs still waiting. */
    public Answer ask(Person person, Ask ask) {
        requireStation();
        if (ask == null || ask.groupId() == null) {
            throw CallBroadcastService.badBroadcast();
        }
        Groups group = groups.findById(ask.groupId()).orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "NOT_ALLOWED"));
        boolean member = groups.findMembersOf(group.getId()).stream().anyMatch(each -> each.getId().equals(person.getId()));
        if (!member && !CallRoles.isStaff(person)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ALLOWED");
        }
        Kind kind = broadcasts.kindOf(ask.kind());
        if (kind != Kind.CARD && kind != Kind.SCREEN) {
            throw CallBroadcastService.badBroadcast();
        }
        String title = broadcasts.cleanTitle(ask.title());
        Card card = kind == Kind.CARD ? broadcasts.cleanCard(ask.card()) : null;
        int minutes = ask.minutes() == null ? 0 : ask.minutes();
        if (minutes < 1 || minutes > Math.max(1, settings.getStationMaxMinutes())) {
            throw CallBroadcastService.badBroadcast();
        }
        Target target = targetOf(ask.screens());
        broadcasts.requireSource(kind);
        Instant now = clock.instant();
        Request request = new Request();
        request.kind = kind;
        request.title = title;
        request.card = card;
        request.minutes = minutes;
        request.target = target;
        request.groupId = group.getId();
        request.groupName = group.getName();
        request.requesterUid = person.getUid();
        request.requesterName = person.getName();
        request.courses = classesOf(person);
        request.createdAt = now;
        synchronized (this) {
            requests.values().stream()
                    .filter(each -> each.requesterUid.equals(person.getUid()) && each.status == Status.WAITING)
                    .forEach(each -> each.status = Status.CANCELLED);
            request.id = newId();
            requests.put(request.id, request);
            forgetOld(now);
        }
        return new Answer(now, view(request), null);
    }

    /** The requests a teacher decides on, waiting first; ?course= keeps those for one class. */
    public Listing forStaff(Person person, String course) {
        requireStation();
        CallRoles.requireStaff(person);
        String wanted = course == null || course.isBlank() ? null : course.trim().toUpperCase(Locale.ROOT);
        List<View> waiting = new ArrayList<>();
        List<View> rest = new ArrayList<>();
        synchronized (this) {
            for (Request request : requests.values()) {
                if (wanted != null && !request.courses.contains(wanted)) {
                    continue;
                }
                View view = view(request);
                (Status.WAITING.name().equals(view.state()) ? waiting : rest).add(view);
            }
        }
        java.util.Collections.reverse(rest);
        waiting.addAll(rest);
        return new Listing(clock.instant(), waiting);
    }

    /** A student's own requests, newest first; their panel asking keeps their approved screen segment going. */
    public Listing mine(Person person) {
        requireStation();
        List<View> mine = new ArrayList<>();
        synchronized (this) {
            for (Request request : requests.values()) {
                if (!request.requesterUid.equals(person.getUid())) {
                    continue;
                }
                if (request.broadcastId != null) {
                    broadcasts.heardFromSource(request.broadcastId, person.getUid());
                }
                mine.add(0, view(request));
            }
        }
        return new Listing(clock.instant(), mine);
    }

    /** A teacher approves a waiting segment: it starts on the next beat on the screens that take it. */
    public Answer approve(Person teacher, String id, Approval approval) {
        requireStation();
        CallRoles.requireStaff(teacher);
        Request request = find(id);
        synchronized (this) {
            if (request.status != Status.WAITING) {
                throw new CallException(HttpStatus.CONFLICT, "BAD_BROADCAST");
            }
        }
        CallBroadcastService.requireReleases(request.kind, approval == null ? null : approval.releasesOnFile());
        Map<Long, String> rooms = roomsFor(request, clock.instant());
        CallBroadcastService.Answer started = broadcasts.startSegment(teacher, request.kind, request.title, request.card,
                request.requesterUid, rooms, request.minutes, request.id);
        synchronized (this) {
            request.status = Status.APPROVED;
            request.broadcastId = started.broadcast().id();
            request.startsAt = started.broadcast().startsAt();
        }
        return new Answer(started.serverTime(), view(request), started.broadcast());
    }

    /**
     * Takes a request back: its student cancels it, a teacher declines it. An approved segment that
     * is still going ends.
     */
    public Answer cancel(Person person, String id) {
        requireStation();
        Request request = find(id);
        boolean staff = CallRoles.isStaff(person);
        if (!staff && !request.requesterUid.equals(person.getUid())) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_YOURS");
        }
        String broadcastId;
        synchronized (this) {
            broadcastId = request.broadcastId;
            if (request.status == Status.WAITING) {
                request.status = staff && !request.requesterUid.equals(person.getUid()) ? Status.DECLINED : Status.CANCELLED;
            }
        }
        if (broadcastId != null) {
            broadcasts.stop(broadcastId);
        }
        return new Answer(clock.instant(), view(request), null);
    }

    /** The present pass for an approved screen segment, for the student whose screen it is. */
    public Object pass(Person person, String id) {
        requireStation();
        Request request = find(id);
        if (!request.requesterUid.equals(person.getUid())) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_YOURS");
        }
        if (request.broadcastId == null) {
            throw CallBroadcastService.notFound();
        }
        return broadcasts.pass(person, request.broadcastId);
    }

    // ---- inside ----

    private void requireStation() {
        if (!settings.isEnabled() || !settings.isStationEnabled()) {
            throw new CallException(HttpStatus.NOT_FOUND, "BROADCASTS_OFF");
        }
    }

    private synchronized Request find(String id) {
        Request request = requests.get(id == null ? "" : id);
        if (request == null) {
            throw CallBroadcastService.notFound();
        }
        return request;
    }

    private static Target targetOf(String screens) {
        try {
            return Target.valueOf(screens == null ? "" : screens.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw CallBroadcastService.badBroadcast();
        }
    }

    // The requester's classes: the class groups (courses.class-groups) they belong to, as the classes are named.
    private List<String> classesOf(Person person) {
        Map<String, String> named = courses.getGroupNames().stream()
                .collect(Collectors.toMap(name -> name.toUpperCase(Locale.ROOT), name -> name, (first, second) -> first));
        return groups.findGroupsByPersonId(person.getId()).stream()
                .map(group -> group.getName() == null ? "" : group.getName().toUpperCase(Locale.ROOT))
                .filter(named::containsKey).distinct().toList();
    }

    // The screens a segment goes to: every school screen taking school segments, or the screens of the
    // requester's classes' rooms and those that also take one of those classes.
    private Map<Long, String> roomsFor(Request request, Instant now) {
        Set<String> classes = Set.copyOf(request.courses);
        Map<Long, String> rooms = new LinkedHashMap<>();
        for (CallBroadcastScreens.Paired screen : screens.all(now)) {
            CallBroadcastChannels.Channels channels = screens.channelsOf(screen.id());
            boolean takes = request.target == Target.SCHOOL ? channels.school()
                    : (CallContextType.COURSE.name().equals(screen.contextType())
                            && classes.contains(screen.contextKey().toUpperCase(Locale.ROOT)))
                            || channels.courses().stream().anyMatch(classes::contains);
            if (takes) {
                rooms.put(screen.id(), screen.roomName());
            }
        }
        if (rooms.isEmpty()) {
            throw new CallException(HttpStatus.CONFLICT, "NO_SCREENS");
        }
        return rooms;
    }

    private View view(Request request) {
        Status status = request.status;
        if (status == Status.APPROVED && request.broadcastId != null) {
            Optional<CallBroadcast.State> state = broadcasts.stateOf(request.broadcastId);
            status = state.map(each -> switch (each) {
                case COUNTING -> Status.APPROVED;
                case LIVE -> Status.LIVE;
                case ENDED, CANCELLED -> Status.ENDED;
            }).orElse(Status.ENDED);
        }
        return new View(request.id, request.kind.name(), request.title, request.card, request.minutes, request.target.name(),
                status.name(), request.groupId, request.groupName, request.requesterName, request.courses, request.createdAt,
                request.broadcastId, request.startsAt);
    }

    private String newId() {
        String id;
        do {
            byte[] bytes = new byte[12];
            random.nextBytes(bytes);
            id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        } while (requests.containsKey(id));
        return id;
    }

    private void forgetOld(Instant now) {
        requests.values().removeIf(request -> request.createdAt.isBefore(now.minus(KEEP_FOR)));
        while (requests.size() > KEEP_AT_MOST) {
            requests.remove(requests.keySet().iterator().next());
        }
    }
}
