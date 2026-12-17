package com.open.spring.mvc.calls.wall;

import java.util.Set;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.kit.CallSupervisionSource;

/**
 * A teacher watching from the wall supervises a call only when calls.wall.counts-as-supervision is on.
 * Off (the default) the wall never lets a mentor into a students' call.
 */
@Component
public class CallWallSupervision implements CallSupervisionSource {

    private final CallWallService wall;
    private final CallWallSettings settings;

    public CallWallSupervision(CallWallService wall, CallWallSettings settings) {
        this.wall = wall;
        this.settings = settings;
    }

    @Override
    public Set<CallParticipant> supervisors(String roomName) {
        return settings.isCountsAsSupervision() ? wall.watchersIn(roomName) : Set.of();
    }
}
