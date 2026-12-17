package com.open.spring.mvc.calls.captions;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/** The room envelope's captions key, {on: true, language}, while captions are on in a call. */
@Component
public class CallCaptionsSection implements CallRoomStateSection {

    private final CallCaptionsService captions;

    public CallCaptionsSection(CallCaptionsService captions) {
        this.captions = captions;
    }

    @Override
    public String name() {
        return "captions";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return captions.stateFor(room);
    }
}
