package com.open.spring.mvc.calls.code;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/**
 * walk in the room's state (url, presenter, file, hunk, line, seq, headSha: a late joiner lands on the same line)
 * and in a paired TV's feed (the current hunk at room scale, by role).
 */
@Component
public class CallWalkSections implements CallRoomStateSection, CallDisplayFeedSection {

    private final CallWalks walks;

    public CallWalkSections(CallWalks walks) {
        this.walks = walks;
    }

    @Override
    public String name() {
        return "walk";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return walks.stateFor(room).map(Object.class::cast);
    }

    @Override
    public int maxBytes() {
        return 4096;
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        return walks.forTv(room.getRoomName()).map(Object.class::cast);
    }

    @Override
    public int maxFeedBytes() {
        return 8192;
    }
}
