package com.open.spring.mvc.calls.pointer;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/** The room envelope's pointer key, {muted: true}, while a moderator has muted pointers. */
@Component
public class CallPointerSection implements CallRoomStateSection {

    private final CallPointerService pointers;

    public CallPointerSection(CallPointerService pointers) {
        this.pointers = pointers;
    }

    @Override
    public String name() {
        return "pointer";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return pointers.stateFor(room);
    }
}
