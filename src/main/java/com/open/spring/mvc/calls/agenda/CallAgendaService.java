package com.open.spring.mvc.calls.agenda;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallPolicy;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.person.Person;

/**
 * A board call's agenda (a mentor hour): its sections, the one running now and when its time is up, held in
 * memory per room so every page and the TV read the same timer from the room envelope (CallAgendaSection).
 * The team (members of the call's group, its mentor included) and the moderators steer it from inside the
 * call; anyone allowed in the room reads it. It is cleared when the call ends, and a restart of Spring
 * forgets it, which the pages say. No table: the minutes are the call's record.
 */
@Service
public class CallAgendaService {

    /** The purpose of a board call, one of calls.purposes. */
    public static final String BOARD = "board";
    public static final String NOT_A_BOARD_CALL = "NOT_A_BOARD_CALL";
    public static final String AGENDA_NOT_RUNNING = "AGENDA_NOT_RUNNING";
    public static final String NOT_IN_CALL = "NOT_IN_CALL";
    public static final String NOT_ON_THE_TEAM = "NOT_ON_THE_TEAM";
    public static final String BAD_AGENDA = "BAD_AGENDA";

    // A section's key, as the agenda panel's entry on Pages (data/call_panels/agenda.yml) names it: a
    // lowercase word with dashes.
    private static final Pattern KEY = Pattern.compile("[a-z][a-z0-9-]{0,31}");

    /** One section: its key and its minutes. */
    public record Section(String key, int minutes) {}

    /**
     * An agenda as the envelope carries it. index is the section running now; once the last one is done it is
     * the number of sections. endsAt is when the running section's time is up, or null when nothing runs.
     */
    public record Agenda(List<Section> sections, int index, Instant endsAt, boolean running) {

        Map<String, Object> view() {
            Map<String, Object> view = new LinkedHashMap<>();
            List<Map<String, Object>> list = new ArrayList<>();
            sections.forEach(section -> list.add(Map.of("key", section.key(), "minutes", section.minutes())));
            view.put("sections", list);
            view.put("index", index);
            view.put("endsAt", endsAt == null ? null : endsAt.toString());
            view.put("running", running);
            return view;
        }
    }

    private static final Agenda NOT_STARTED = new Agenda(List.of(), 0, null, false);

    private final CallRoomService rooms;
    private final CallPresence presence;
    private final CallTokenService tokens;
    private final CallDirectory directory;
    private final GroupsJpaRepository groups;
    private final CallPolicySettings policy;
    private final CallAgendaProperties limits;
    private final Clock clock;
    private final Map<String, Agenda> agendas = new ConcurrentHashMap<>();

    @Autowired
    public CallAgendaService(CallRoomService rooms, CallPresence presence, CallTokenService tokens,
            CallDirectory directory, GroupsJpaRepository groups, CallPolicySettings policy, CallAgendaProperties limits) {
        this(rooms, presence, tokens, directory, groups, policy, limits, Clock.systemUTC());
    }

    public CallAgendaService(CallRoomService rooms, CallPresence presence, CallTokenService tokens,
            CallDirectory directory, GroupsJpaRepository groups, CallPolicySettings policy, CallAgendaProperties limits,
            Clock clock) {
        this.rooms = rooms;
        this.presence = presence;
        this.tokens = tokens;
        this.directory = directory;
        this.groups = groups;
        this.policy = policy;
        this.limits = limits;
        this.clock = clock;
    }

    /** The agenda of a room, while it has one. */
    public Optional<Agenda> agendaOf(String roomName) {
        return Optional.ofNullable(agendas.get(roomName));
    }

    /** GET: where the agenda is, for anyone allowed in the room; a board call not started reads as not running. */
    public Map<String, Object> read(Person person, long callId) {
        CallRoomEntity room = boardRoom(person, callId);
        return agendas.getOrDefault(room.getRoomName(), NOT_STARTED).view();
    }

    /** Starts (or starts over) with these sections; the first one runs for its minutes from now. */
    public Map<String, Object> start(Person person, long callId, List<Section> sections) {
        CallRoomEntity room = steerable(person, callId);
        List<Section> checked = checked(sections);
        return save(room, new Agenda(checked, 0, clock.instant().plus(minutes(checked.get(0))), true));
    }

    /** The next section runs for its minutes from now; after the last one the agenda is done. */
    public Map<String, Object> next(Person person, long callId) {
        CallRoomEntity room = steerable(person, callId);
        Agenda now = running(room);
        int index = now.index() + 1;
        if (index >= now.sections().size()) {
            return save(room, new Agenda(now.sections(), now.sections().size(), null, false));
        }
        return save(room, new Agenda(now.sections(), index, clock.instant().plus(minutes(now.sections().get(index))), true));
    }

    /** Stops the timer where it is; the sections stay, so every page shows where the team stopped. */
    public Map<String, Object> stop(Person person, long callId) {
        CallRoomEntity room = steerable(person, callId);
        Agenda now = running(room);
        return save(room, new Agenda(now.sections(), now.index(), null, false));
    }

    /** The call is over: its agenda goes with it (the minutes in the chat are what stays). */
    @EventListener
    public void ended(CallEnded event) {
        agendas.remove(event.room().getRoomName());
    }

    private Map<String, Object> save(CallRoomEntity room, Agenda agenda) {
        agendas.put(room.getRoomName(), agenda);
        directory.publish(room.getRoomName());
        return agenda.view();
    }

    private CallRoomEntity boardRoom(Person person, long callId) {
        CallRoomEntity room = rooms.find(person, callId);
        if (!BOARD.equals(room.getPurpose())) {
            throw new CallException(HttpStatus.CONFLICT, NOT_A_BOARD_CALL);
        }
        return room;
    }

    // Someone in the call who is on the team (a member of its group) or may moderate it.
    private CallRoomEntity steerable(Person person, long callId) {
        CallRoomEntity room = boardRoom(person, callId);
        var participant = tokens.participant(person);
        if (!presence.isPresent(room.getRoomName(), participant.identity())) {
            throw new CallException(HttpStatus.FORBIDDEN, NOT_IN_CALL);
        }
        if (!CallPolicy.canModerate(policy, participant) && !onTheTeam(person, room)) {
            throw new CallException(HttpStatus.FORBIDDEN, NOT_ON_THE_TEAM);
        }
        return room;
    }

    private boolean onTheTeam(Person person, CallRoomEntity room) {
        if (room.getContextType() != CallContextType.GROUP || person.getId() == null) {
            return false;
        }
        long groupId = Long.parseLong(room.getContextKey());
        return groups.findGroupsByPersonId(person.getId()).stream()
                .anyMatch(group -> Long.valueOf(groupId).equals(group.getId()));
    }

    private Agenda running(CallRoomEntity room) {
        Agenda now = agendas.get(room.getRoomName());
        if (now == null || !now.running()) {
            throw new CallException(HttpStatus.CONFLICT, AGENDA_NOT_RUNNING);
        }
        return now;
    }

    private List<Section> checked(List<Section> sections) {
        if (sections == null || sections.isEmpty() || sections.size() > limits.getMaxSections()) {
            throw new CallException(HttpStatus.BAD_REQUEST, BAD_AGENDA);
        }
        Set<String> keys = new HashSet<>();
        for (Section section : sections) {
            boolean fits = section != null && section.key() != null && KEY.matcher(section.key()).matches()
                    && section.minutes() >= 1 && section.minutes() <= limits.getMaxMinutes() && keys.add(section.key());
            if (!fits) {
                throw new CallException(HttpStatus.BAD_REQUEST, BAD_AGENDA);
            }
        }
        return List.copyOf(sections);
    }

    private static Duration minutes(Section section) {
        return Duration.ofMinutes(section.minutes());
    }
}
