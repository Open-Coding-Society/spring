package com.open.spring.mvc.calls.lifecycle;

import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;

/** A person arrived in a call (their first connection; another tab is not a join). */
public record CallJoined(CallRoomEntity room, CallParticipant participant) {
}
