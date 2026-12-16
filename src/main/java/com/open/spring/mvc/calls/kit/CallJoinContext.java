package com.open.spring.mvc.calls.kit;

import java.util.Collection;

import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;

/** Someone about to join a call that CallPolicy allowed, and who is in it now (supervisors from sources included). */
public record CallJoinContext(CallRoomEntity room, CallParticipant joining, Collection<CallParticipant> present) {
}
