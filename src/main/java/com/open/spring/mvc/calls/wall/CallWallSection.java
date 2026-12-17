package com.open.spring.mvc.calls.wall;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/** The room envelope's wall key, {watching: [names], listening: [names]}, while a wall watches the call. */
@Component
public class CallWallSection implements CallRoomStateSection {

    private final CallWallService wall;

    public CallWallSection(CallWallService wall) {
        this.wall = wall;
    }

    @Override
    public String name() {
        return "wall";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return wall.stateFor(room);
    }
}
