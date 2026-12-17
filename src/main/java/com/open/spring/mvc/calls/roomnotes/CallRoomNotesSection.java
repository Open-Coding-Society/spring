package com.open.spring.mvc.calls.roomnotes;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/** The room envelope's notes key, {running: true, ok: [...]}, while the room TV takes notes. */
@Component
public class CallRoomNotesSection implements CallRoomStateSection {

    private final CallRoomNotesService notes;

    public CallRoomNotesSection(CallRoomNotesService notes) {
        this.notes = notes;
    }

    @Override
    public String name() {
        return "notes";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return notes.stateFor(room);
    }
}
