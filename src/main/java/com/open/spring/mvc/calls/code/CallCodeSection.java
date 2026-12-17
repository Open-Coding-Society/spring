package com.open.spring.mvc.calls.code;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/** The room envelope's code key, {identity, language, title}, while someone shares code. */
@Component
public class CallCodeSection implements CallRoomStateSection {

    private final CallCodeSnapshots snapshots;

    public CallCodeSection(CallCodeSnapshots snapshots) {
        this.snapshots = snapshots;
    }

    @Override
    public String name() {
        return "code";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return snapshots.stateFor(room);
    }
}
