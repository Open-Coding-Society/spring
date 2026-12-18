package com.open.spring.mvc.calls.kit;

import java.util.Optional;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTokenService;

/** A paired TV's pass into its room's own call (camera and mic), when its feature allows it now; empty otherwise. */
public interface CallDisplayRoomPass {

    Optional<CallTokenService.JoinToken> roomPassFor(long screenId, CallRoomEntity room);
}
