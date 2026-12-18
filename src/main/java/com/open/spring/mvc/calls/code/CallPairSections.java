package com.open.spring.mvc.calls.code;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/** pair in the room's state (order, driver, the turn's clock) and in a paired TV's feed (the countdown only). */
@Component
public class CallPairSections implements CallRoomStateSection, CallDisplayFeedSection {

    private final CallPairs pairs;

    public CallPairSections(CallPairs pairs) {
        this.pairs = pairs;
    }

    @Override
    public String name() {
        return "pair";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return pairs.stateFor(room).map(Object.class::cast);
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        return pairs.forTv(room.getRoomName()).map(Object.class::cast);
    }
}
