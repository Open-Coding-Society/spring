package com.open.spring.mvc.calls.helpline;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallRoomJpaRepository;
import com.open.spring.mvc.calls.CallRules;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.groups.CapstoneGroupMap;
import com.open.spring.mvc.groups.GroupChatIdentityService.AuthenticatedIdentity;
import com.open.spring.mvc.groups.GroupChatRealtimeService;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.helpdesk.HelpDeskRules;
import com.open.spring.mvc.helpdesk.HelpDeskService;
import com.open.spring.mvc.helpdesk.HelpDeskViews.RequestView;
import com.open.spring.mvc.person.Person;

/**
 * The help line: Help Desk requests a capstone team's students put on their team's line, waiting in a
 * course, and the team's mentor visiting to answer one. Help Desk's requests are only read, through its
 * service; the calls-owned help_request_teams keeps the link and the visit. What leaves here names teams and
 * ticket numbers, never a student, a description or a lesson.
 */
@Service
public class HelpLineService {

    /** Rows a TV shows at most; the count still says how many wait. */
    static final int TV_ROWS = 5;
    private static final Logger logger = LoggerFactory.getLogger(HelpLineService.class);
    // Help Desk's board marks the viewer's own requests; the TV is no one.
    private static final Person NO_VIEWER = new Person();

    // Read lazily: calls boot on their own (CallsBootTest), and the help line answers 503 HELP_DESK_UNAVAILABLE
    // in a context that has no Help Desk or capstone group map, while the TV simply shows no help line.
    private final Supplier<HelpDeskService> helpDesk;
    private final HelpLineStore store;
    private final HelpLineVisits visits;
    private final HelpLineProperties properties;
    private final GroupsJpaRepository groups;
    private final MentorAccess mentors;
    private final Supplier<CapstoneGroupMap> teams;
    private final GroupChatRealtimeService chats;
    private final CallRoomJpaRepository rooms;
    private final CallRules rules;
    private final Clock clock;

    @Autowired
    public HelpLineService(ObjectProvider<HelpDeskService> helpDesk, HelpLineStore store, HelpLineVisits visits,
            HelpLineProperties properties, GroupsJpaRepository groups, MentorAccess mentors,
            ObjectProvider<CapstoneGroupMap> teams, GroupChatRealtimeService chats, CallRoomJpaRepository rooms,
            CallRules rules) {
        this(helpDesk::getIfAvailable, store, visits, properties, groups, mentors, teams::getIfAvailable, chats, rooms,
                rules, Clock.systemUTC());
    }

    public HelpLineService(HelpDeskService helpDesk, HelpLineStore store, HelpLineVisits visits,
            HelpLineProperties properties, GroupsJpaRepository groups, MentorAccess mentors, CapstoneGroupMap teams,
            GroupChatRealtimeService chats, CallRoomJpaRepository rooms, CallRules rules, Clock clock) {
        this(() -> helpDesk, store, visits, properties, groups, mentors, () -> teams, chats, rooms, rules, clock);
    }

    private HelpLineService(Supplier<HelpDeskService> helpDesk, HelpLineStore store, HelpLineVisits visits,
            HelpLineProperties properties, GroupsJpaRepository groups, MentorAccess mentors,
            Supplier<CapstoneGroupMap> teams, GroupChatRealtimeService chats, CallRoomJpaRepository rooms, CallRules rules,
            Clock clock) {
        this.helpDesk = helpDesk;
        this.store = store;
        this.visits = visits;
        this.properties = properties;
        this.groups = groups;
        this.mentors = mentors;
        this.teams = teams;
        this.chats = chats;
        this.rooms = rooms;
        this.rules = rules;
        this.clock = clock;
    }

    /** GET /queue?course=: the teams waiting in one course (every course when blank), and a mentor's open visits. */
    public Map<String, Object> queue(Person viewer, String course) {
        String code = course(course);
        List<Map<String, Object>> line = waiting(viewer, code, true);
        Map<String, Object> out = summary(code, line, line);
        if (CallRoles.isMentor(viewer)) {
            out.put("visits", visits.activeFor(viewer.getUid()).stream().map(visit -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("ticket", visit.ticket());
                row.put("team", visit.team());
                row.put("groupId", visit.groupId());
                row.put("expiresAt", visit.until().toString());
                return row;
            }).toList());
        }
        return out;
    }

    /** What a course room's TV shows: empty while no team waits, or for a course code this site doesn't use. */
    public Optional<Map<String, Object>> forDisplay(String courseRoomKey) {
        String code;
        try {
            code = HelpDeskRules.course(courseRoomKey);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        if (code == null || helpDesk.get() == null) {
            return Optional.empty();
        }
        List<Map<String, Object>> line = waiting(NO_VIEWER, code, false);
        return line.isEmpty() ? Optional.empty()
                : Optional.of(summary(code, line, line.subList(0, Math.min(TV_ROWS, line.size()))));
    }

    /** POST /requests/{id}/team {groupId}: the request's own student puts it on their capstone team's line. */
    public Map<String, Object> linkTeam(Person student, String requestId, Long groupId) {
        if (!CallRoles.isMinor(student)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_STUDENT");
        }
        if (groupId == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, "GROUP_REQUIRED");
        }
        RequestView request = request(student, requestId);
        if (!student.getUid().equals(request.requester().uid())) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_YOUR_REQUEST");
        }
        if (!"open".equals(request.status())) {
            throw new CallException(HttpStatus.CONFLICT, "NOT_WAITING");
        }
        Groups group = groups.findById(groupId).orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "GROUP_NOT_FOUND"));
        if (!teams().all().containsValue(group.getName())) {
            throw new CallException(HttpStatus.BAD_REQUEST, "NOT_A_TEAM");
        }
        boolean onTeam = groups.findMembersOf(groupId).stream()
                .anyMatch(member -> member != null && student.getId().equals(member.getId()));
        if (!onTeam) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ON_THE_TEAM");
        }
        HelpLineTicket ticket = store.link(request.id(), groupId, group.getName(), request.course(), student.getUid(),
                clock.instant()).orElseThrow(() -> new CallException(HttpStatus.CONFLICT, "ALREADY_LINKED"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ticket", ticket.ticket());
        out.put("requestId", ticket.requestId());
        out.put("groupId", ticket.groupId());
        out.put("team", ticket.team());
        return out;
    }

    /**
     * POST /requests/{id}/visit: the team's own mentor answers a ticket. It leaves the line, a visit opens for
     * calls.mentors.visit-minutes (at most calls.mentors.max-visits at once), and the mentor says so in the
     * team's chat. Joining the call still waits for a teacher (CallPolicy).
     */
    public Map<String, Object> visit(Person mentor, String requestId) {
        CallRoles.requireMentor(mentor);
        HelpLineTicket ticket = store.byRequest(cleanId(requestId))
                .orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "NOT_A_TEAM_REQUEST"));
        if (!"open".equals(request(mentor, requestId).status())) {
            throw new CallException(HttpStatus.CONFLICT, "NOT_WAITING");
        }
        if (ticket.visited()) {
            throw new CallException(HttpStatus.CONFLICT, "ALREADY_VISITED");
        }
        if (mentors.refusesGroup(mentor, ticket.groupId())) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_YOUR_TEAM");
        }
        if (visits.activeFor(mentor.getUid()).size() >= properties.getMaxVisits()) {
            throw new CallException(HttpStatus.CONFLICT, "TOO_MANY_VISITS");
        }
        Instant now = clock.instant();
        if (!store.markVisited(ticket.requestId(), mentor.getUid(), mentor.getName(), now)) {
            throw new CallException(HttpStatus.CONFLICT, "ALREADY_VISITED");
        }
        Instant until = now.plus(Duration.ofMinutes(properties.getVisitMinutes()));
        visits.open(new HelpLineVisits.Visit(mentor.getUid(), ticket.groupId(), ticket.ticket(), ticket.team(), until));
        say(mentor, ticket);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ticket", ticket.ticket());
        out.put("requestId", ticket.requestId());
        out.put("groupId", ticket.groupId());
        out.put("team", ticket.team());
        out.put("expiresAt", until.toString());
        out.put("teacherHere", teacherHere(ticket.groupId()));
        return out;
    }

    // The open team requests in Help Desk's own order (most urgent, then longest waiting), not yet visited.
    private List<Map<String, Object>> waiting(Person viewer, String code, boolean withIds) {
        List<RequestView> open = helpDesk().board(viewer, HelpDeskRules.Status.OPEN, code, null);
        Map<String, HelpLineTicket> tickets = store.byRequests(open.stream().map(RequestView::id).toList());
        long now = clock.millis();
        List<Map<String, Object>> line = new ArrayList<>();
        for (RequestView request : open) {
            HelpLineTicket ticket = tickets.get(request.id());
            if (ticket == null || ticket.visited()) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("ticket", ticket.ticket());
            row.put("team", ticket.team());
            row.put("waitedMinutes", Math.max(0, (now - request.createdAt()) / 60_000L));
            if (withIds) {
                row.put("requestId", ticket.requestId());
                row.put("groupId", ticket.groupId());
            }
            line.add(row);
        }
        return line;
    }

    private static Map<String, Object> summary(String code, List<Map<String, Object>> line, List<Map<String, Object>> shown) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("course", code);
        out.put("waiting", line.size());
        out.put("next", line.isEmpty() ? null : line.get(0).get("team"));
        out.put("teams", List.copyOf(shown));
        return out;
    }

    private void say(Person mentor, HelpLineTicket ticket) {
        String line = "Coming to help with help line #" + ticket.ticket() + ". I'll join the team call once a teacher is in.";
        try {
            chats.publishMessage(ticket.groupId(), line, null, new AuthenticatedIdentity(mentor.getUid(), mentor.getName()));
        } catch (RuntimeException e) {
            logger.warn("Could not post a help line visit in group {}: {}", ticket.groupId(), e.getMessage());
        }
    }

    private boolean teacherHere(long groupId) {
        return rooms.findByContextTypeAndContextKey(CallContextType.GROUP, String.valueOf(groupId))
                .map(room -> rules.hasSupervisor(room.getRoomName())).orElse(false);
    }

    private RequestView request(Person viewer, String requestId) {
        try {
            return helpDesk().view(viewer, cleanId(requestId));
        } catch (ResponseStatusException e) {
            if (e.getStatusCode().value() == HttpStatus.NOT_FOUND.value()) {
                throw new CallException(HttpStatus.NOT_FOUND, "REQUEST_NOT_FOUND");
            }
            throw new CallException(HttpStatus.valueOf(e.getStatusCode().value()), "HELP_DESK_REFUSED");
        }
    }

    private static String cleanId(String requestId) {
        if (requestId == null || requestId.isBlank() || requestId.length() > 64) {
            throw new CallException(HttpStatus.NOT_FOUND, "REQUEST_NOT_FOUND");
        }
        return requestId.trim();
    }

    private static String course(String course) {
        try {
            return HelpDeskRules.course(course);
        } catch (RuntimeException e) {
            throw new CallException(HttpStatus.BAD_REQUEST, "BAD_COURSE");
        }
    }

    private HelpDeskService helpDesk() {
        HelpDeskService service = helpDesk.get();
        if (service == null) {
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "HELP_DESK_UNAVAILABLE");
        }
        return service;
    }

    private CapstoneGroupMap teams() {
        CapstoneGroupMap map = teams.get();
        if (map == null) {
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "HELP_DESK_UNAVAILABLE");
        }
        return map;
    }
}
