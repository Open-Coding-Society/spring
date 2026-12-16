package com.open.spring.mvc.calls.lifecycle;

import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;

/** A person's last connection to a call ended; supervisorsLeft is how many supervisors are still in it. */
public record CallLeft(CallRoomEntity room, CallParticipant participant, int supervisorsLeft) {
}
