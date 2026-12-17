package com.open.spring.mvc.calls.stage;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/**
 * The stage in the room envelope (every page in the call: the lineup with who presents) and in a paired
 * TV's feed (labels and places only, whatever supervisorPresent says: a TV never names a student in a
 * queue, and a presenter's own name shows only on their pane, which the display list carries).
 */
@Component
public class CallStageSection implements CallRoomStateSection, CallDisplayFeedSection {

    private final CallStageService stage;

    public CallStageSection(CallStageService stage) {
        this.stage = stage;
    }

    @Override
    public String name() {
        return "stage";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return stage.state(room.getRoomName()).map(view -> view);
    }

    @Override
    public int maxBytes() {
        return CallStageService.MAX_BYTES;
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        return stage.tv(room.getRoomName(), now).map(view -> view);
    }
}
