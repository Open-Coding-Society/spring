package com.open.spring.mvc.calls.code;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/** site in the room's state (for the remote and Watch along) and in that room's TV feed (the frame, by role). */
@Component
public class CallSiteSections implements CallRoomStateSection, CallDisplayFeedSection {

    private final CallSites sites;

    public CallSiteSections(CallSites sites) {
        this.sites = sites;
    }

    @Override
    public String name() {
        return "site";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return sites.stateFor(room).map(Object.class::cast);
    }

    @Override
    public int maxBytes() {
        return 4096;
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        return sites.forTv(room.getRoomName()).map(Object.class::cast);
    }
}
