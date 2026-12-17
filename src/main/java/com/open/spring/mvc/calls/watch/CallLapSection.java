package com.open.spring.mvc.calls.watch;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/** The room's "lap" section: {open, watching}, so the teacher's panel and the student's ask know. Galène only. */
@Component
public class CallLapSection implements CallRoomStateSection {

    private final CallWatchService watch;
    private final CallsProperties properties;

    public CallLapSection(CallWatchService watch, CallsProperties properties) {
        this.watch = watch;
        this.properties = properties;
    }

    @Override
    public String name() {
        return "lap";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        if (properties.isMesh()) {
            return Optional.empty();
        }
        return Optional.of(watch.state(room.getRoomName()));
    }
}
