package com.open.spring.mvc.calls.code;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/** board in the room's state (it's on the TV, and who showed it) and in a paired TV's feed (the columns). */
@Component
public class CallBoardSections implements CallRoomStateSection, CallDisplayFeedSection {

    private final CallBoards boards;

    public CallBoardSections(CallBoards boards) {
        this.boards = boards;
    }

    @Override
    public String name() {
        return "board";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return boards.stateFor(room);
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        return boards.forTv(room.getRoomName()).map(Object.class::cast);
    }

    @Override
    public int maxFeedBytes() {
        return 8192;
    }
}
