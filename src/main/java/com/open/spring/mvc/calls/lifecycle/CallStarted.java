package com.open.spring.mvc.calls.lifecycle;

import com.open.spring.mvc.calls.CallRoomEntity;

/** A call went live: its first person arrived. Published for Galène and mesh calls alike. */
public record CallStarted(CallRoomEntity room, String starterUid) {
}
