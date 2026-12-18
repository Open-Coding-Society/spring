package com.open.spring.mvc.github.brief;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallAttendanceEntity;
import com.open.spring.mvc.calls.CallAttendanceJpaRepository;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomJpaRepository;

/**
 * When a team's last call ended, for the brief's default since. A group has one call room: when its call is over,
 * the room's endedAt; while a call runs (the room forgets the last end when it starts again), the latest time
 * someone left the room before this call started, within calls.github.brief-max-days. Empty when Spring has neither.
 */
@Component
public class LastCallEnd {

    private final CallRoomJpaRepository rooms;
    private final CallAttendanceJpaRepository attendance;
    private final GitHubBriefProperties properties;

    public LastCallEnd(CallRoomJpaRepository rooms, CallAttendanceJpaRepository attendance, GitHubBriefProperties properties) {
        this.rooms = rooms;
        this.attendance = attendance;
        this.properties = properties;
    }

    public Optional<Instant> of(long groupId) {
        Optional<CallRoomEntity> found = rooms.findByContextTypeAndContextKey(CallContextType.GROUP, Long.toString(groupId));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        CallRoomEntity room = found.get();
        if (room.getEndedAt() != null) {
            return Optional.of(room.getEndedAt());
        }
        Instant started = room.getStartedAt();
        if (started == null || room.getId() == null) {
            return Optional.empty();
        }
        Instant from = started.minus(Duration.ofDays(properties.getBriefMaxDays()));
        return attendance.findByCallRoomIdAndLeftAtGreaterThanEqualOrderByJoinedAtAsc(room.getId(), from).stream()
                .map(CallAttendanceEntity::getLeftAt)
                .filter(Objects::nonNull)
                .filter(left -> left.isBefore(started))
                .max(Comparator.naturalOrder());
    }
}
