package com.open.spring.mvc.calls.code;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.calls.sharing.CallSeats;
import com.open.spring.mvc.person.Person;

/**
 * Pair mode, one per call: the team members in the call take turns driving (calls.pair.minutes each) while the
 * mentor and the teacher navigate; with mentorCanDrive the call's mentors take turns too. Teachers, guests and
 * devices never drive. Anyone in the call (a moderator or a team member) starts it, moves to the next driver,
 * pauses, resumes or ends it; fewer than two drivers in the call is 409 PAIR_NEEDS_TWO. Next skips anyone who left;
 * someone who comes back keeps their place in the order. In memory, gone when the call ends.
 */
@Service
public class CallPairs {

    /** PUT /api/calls/{id}/pair: {action: start|next|pause|resume, order, mentorCanDrive}. */
    public record PairRequest(String action, List<String> order, Boolean mentorCanDrive) {
    }

    /** The room state section pair; times are ISO-8601 like the envelope's serverTime. remainingMs is set while paused. */
    public record State(List<String> order, int minutes, String turnStartedAt, String turnEndsAt, String driver,
            boolean paused, Long remainingMs, boolean mentorCanDrive, long seq) {

        State(List<String> order, int minutes, Instant turnStartedAt, Instant turnEndsAt, String driver, boolean paused,
                Long remainingMs, boolean mentorCanDrive, long seq) {
            this(order, minutes, turnStartedAt.toString(), turnEndsAt.toString(), driver, paused, remainingMs, mentorCanDrive, seq);
        }

        Instant endsAt() {
            return Instant.parse(turnEndsAt);
        }
    }

    private final CallSeats seats;
    private final CallPresence presence;
    private final CallDirectory directory;
    private final CallPairSettings settings;
    private final Clock clock;
    private final Map<String, State> byRoom = new ConcurrentHashMap<>();

    @Autowired
    public CallPairs(CallSeats seats, CallPresence presence, CallDirectory directory, CallPairSettings settings) {
        this(seats, presence, directory, settings, Clock.systemUTC());
    }

    public CallPairs(CallSeats seats, CallPresence presence, CallDirectory directory, CallPairSettings settings, Clock clock) {
        this.seats = seats;
        this.presence = presence;
        this.directory = directory;
        this.settings = settings;
        this.clock = clock;
    }

    public State act(Person person, long callId, PairRequest body) {
        CallSeats.Seat seat = seats.of(person, callId).requireInCall();
        if (body == null || body.action() == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        String room = seat.roomName();
        State current = byRoom.get(room);
        Instant now = clock.instant();
        State next = switch (body.action()) {
            case "start" -> start(room, current, body, now);
            case "next" -> nextDriver(room, running(current), now);
            case "pause" -> pause(running(current), now);
            case "resume" -> resume(running(current), now);
            default -> throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        };
        byRoom.put(room, next);
        directory.publish(room);
        return next;
    }

    /** DELETE /api/calls/{id}/pair: anyone in the call ends pair mode. */
    public void end(Person person, long callId) {
        CallSeats.Seat seat = seats.of(person, callId).requireInCall();
        if (byRoom.remove(seat.roomName()) != null) {
            directory.publish(seat.roomName());
        }
    }

    public Optional<State> stateFor(CallRoomEntity room) {
        return Optional.ofNullable(byRoom.get(room.getRoomName()));
    }

    /** The TV's countdown: the turn's end (or what's left while paused) and its length. No identity. */
    public Optional<Map<String, Object>> forTv(String roomName) {
        State state = byRoom.get(roomName);
        if (state == null) {
            return Optional.empty();
        }
        Map<String, Object> tv = new LinkedHashMap<>();
        tv.put("turnEndsAt", state.turnEndsAt());
        tv.put("paused", state.paused());
        tv.put("remainingMs", state.remainingMs());
        tv.put("minutes", state.minutes());
        tv.put("seq", state.seq());
        return Optional.of(tv);
    }

    @EventListener
    public void ended(CallEnded event) {
        byRoom.remove(event.room().getRoomName());
    }

    private State start(String room, State current, PairRequest body, Instant now) {
        boolean mentorCanDrive = Boolean.TRUE.equals(body.mentorCanDrive());
        List<String> drivers = drivers(room, mentorCanDrive);
        List<String> order = new ArrayList<>();
        if (body.order() != null && !body.order().isEmpty()) {
            Set<String> seen = new LinkedHashSet<>();
            for (String identity : body.order()) {
                if (identity == null || !drivers.contains(identity) || !seen.add(identity)) {
                    throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
                }
            }
            order.addAll(seen);
        } else {
            order.addAll(drivers);
        }
        if (order.size() < 2) {
            throw new CallException(HttpStatus.CONFLICT, "PAIR_NEEDS_TWO");
        }
        int minutes = Math.max(1, settings.getMinutes());
        return new State(List.copyOf(order), minutes, now, now.plus(Duration.ofMinutes(minutes)), order.get(0), false, null,
                mentorCanDrive, current == null ? 1 : current.seq() + 1);
    }

    private State nextDriver(String room, State state, Instant now) {
        List<String> present = presentIdentities(room);
        int at = state.order().indexOf(state.driver());
        String driver = null;
        for (int step = 1; step <= state.order().size(); step++) {
            String candidate = state.order().get((at + step) % state.order().size());
            if (present.contains(candidate)) {
                driver = candidate;
                break;
            }
        }
        if (driver == null) {
            throw new CallException(HttpStatus.CONFLICT, "PAIR_NEEDS_TWO");
        }
        return new State(state.order(), state.minutes(), now, now.plus(Duration.ofMinutes(state.minutes())), driver, false, null,
                state.mentorCanDrive(), state.seq() + 1);
    }

    private static State pause(State state, Instant now) {
        if (state.paused()) {
            return state;
        }
        long remaining = Math.max(0, Duration.between(now, state.endsAt()).toMillis());
        return new State(state.order(), state.minutes(), state.turnStartedAt(), state.turnEndsAt(), state.driver(), true, remaining,
                state.mentorCanDrive(), state.seq() + 1);
    }

    private static State resume(State state, Instant now) {
        if (!state.paused()) {
            return state;
        }
        long remaining = state.remainingMs() == null ? 0 : state.remainingMs();
        Instant endsAt = now.plusMillis(remaining);
        return new State(state.order(), state.minutes(), endsAt.minus(Duration.ofMinutes(state.minutes())), endsAt, state.driver(),
                false, null, state.mentorCanDrive(), state.seq() + 1);
    }

    private static State running(State state) {
        if (state == null) {
            throw new CallException(HttpStatus.NOT_FOUND, "PAIR_NOT_RUNNING");
        }
        return state;
    }

    // The people in the call who may drive, in the order they joined: team members, and mentors when they may.
    private List<String> drivers(String room, boolean mentorCanDrive) {
        List<String> drivers = new ArrayList<>();
        for (CallParticipant participant : presence.present(room)) {
            Set<String> roles = participant.roles();
            boolean mentor = roles.contains(CallRoles.MENTOR);
            if (CallRoles.isStaff(roles) || roles.contains(CallRoles.GUEST) || roles.contains(CallRoles.DISPLAY)
                    || roles.contains(CallRoles.CAPTIONS) || (mentor && !mentorCanDrive)) {
                continue;
            }
            drivers.add(participant.identity());
        }
        return drivers;
    }

    private List<String> presentIdentities(String room) {
        return presence.present(room).stream().map(CallParticipant::identity).toList();
    }
}
