package com.open.spring.mvc.calls.lifecycle;

import java.time.Instant;
import java.util.List;

import com.open.spring.mvc.calls.CallRoomEntity;

/** A call ended (its last person left a while ago, or a moderator ended it), with everyone who was in it. */
public record CallEnded(CallRoomEntity room, Instant startedAt, Instant endedAt, List<CallAttendee> attendees) {

    public CallEnded {
        attendees = attendees == null ? List.of() : List.copyOf(attendees);
    }
}
