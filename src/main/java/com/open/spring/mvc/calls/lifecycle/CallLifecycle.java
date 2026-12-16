package com.open.spring.mvc.calls.lifecycle;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallAttendanceEntity;
import com.open.spring.mvc.calls.CallAttendanceJpaRepository;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;

/**
 * Publishes a call's lifecycle as Spring application events (CallStarted, CallJoined, CallLeft and
 * CallEnded), after CallConnectionService did its own work, for Galène and mesh calls alike: both reach
 * it through the same joins and leaves. A listener that throws is logged and the call goes on. The
 * attendees of an ended call come from its attendance rows.
 */
@Component
public class CallLifecycle {

    private static final Logger logger = LoggerFactory.getLogger(CallLifecycle.class);

    private final ApplicationEventPublisher publisher;
    private final CallAttendanceJpaRepository attendance;
    private final PersonJpaRepository people;

    public CallLifecycle(ApplicationEventPublisher publisher, CallAttendanceJpaRepository attendance,
            PersonJpaRepository people) {
        this.publisher = publisher;
        this.attendance = attendance;
        this.people = people;
    }

    public void started(CallRoomEntity room, CallParticipant starter) {
        publish(new CallStarted(room, starter.uid()));
    }

    public void joined(CallRoomEntity room, CallParticipant participant) {
        publish(new CallJoined(room, participant));
    }

    public void left(CallRoomEntity room, CallParticipant participant, int supervisorsLeft) {
        publish(new CallLeft(room, participant, supervisorsLeft));
    }

    /** The call ended at room.getEndedAt(); its open attendance rows are already closed. */
    public void ended(CallRoomEntity room) {
        Instant startedAt = room.getStartedAt();
        Instant endedAt = room.getEndedAt();
        List<CallAttendee> attendees;
        try {
            attendees = startedAt == null ? List.of() : attendees(room.getId(), startedAt, endedAt);
        } catch (RuntimeException e) {
            logger.error("The attendees of call room {} could not be read for its end", room.getRoomName(), e);
            attendees = List.of();
        }
        publish(new CallEnded(room, startedAt, endedAt, attendees));
    }

    /** Each person once, in the order they first joined, with every stretch they were connected. */
    List<CallAttendee> attendees(Long roomId, Instant startedAt, Instant endedAt) {
        Map<String, List<CallAttendanceEntity>> byUid = new LinkedHashMap<>();
        for (CallAttendanceEntity row : attendance.findByCallRoomIdAndLeftAtGreaterThanEqualOrderByJoinedAtAsc(roomId, startedAt)) {
            boolean inThisCall = endedAt == null || row.getJoinedAt() == null || !row.getJoinedAt().isAfter(endedAt);
            if (row.getUid() != null && inThisCall) {
                byUid.computeIfAbsent(row.getUid(), key -> new ArrayList<>()).add(row);
            }
        }
        List<CallAttendee> out = new ArrayList<>();
        byUid.forEach((uid, rows) -> {
            List<CallInterval> intervals = rows.stream()
                    .map(row -> new CallInterval(row.getJoinedAt(), row.getLeftAt())).toList();
            long seconds = intervals.stream()
                    .filter(interval -> interval.joinedAt() != null && interval.leftAt() != null)
                    .mapToLong(interval -> Math.max(0, Duration.between(interval.joinedAt(), interval.leftAt()).getSeconds()))
                    .sum();
            String roles = rows.get(rows.size() - 1).getRoles();
            Person person = people.findByUid(uid);
            String name = person == null || person.getName() == null ? uid : person.getName();
            out.add(new CallAttendee(uid, name, roles == null ? List.of()
                    : Arrays.stream(roles.split(",")).filter(role -> !role.isBlank()).toList(), intervals, seconds / 60));
        });
        return out;
    }

    private void publish(Object event) {
        try {
            publisher.publishEvent(event);
        } catch (RuntimeException e) {
            logger.error("A listener of {} failed; the call goes on", event.getClass().getSimpleName(), e);
        }
    }
}
