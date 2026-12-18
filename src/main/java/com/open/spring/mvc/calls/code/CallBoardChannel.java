package com.open.spring.mvc.calls.code;

import java.time.Duration;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRelayChannel;
import com.open.spring.mvc.calls.kit.CallRelayPost;
import com.open.spring.mvc.calls.sharing.CallSeats;
import com.open.spring.mvc.calls.video.CallVideoPresenters;
import com.open.spring.mvc.person.Person;

/**
 * The relay's board channel: "Show the board on the TV" posts the board's summary (CallBoards keeps it), at most
 * once a second. Only the presenter on stage or a moderator may post. Drawn on the room TV.
 */
@Component
public class CallBoardChannel implements CallRelayChannel {

    private final CallBoards boards;
    private final CallSeats seats;
    private final CallVideoPresenters presenters;

    public CallBoardChannel(CallBoards boards, CallSeats seats, CallVideoPresenters presenters) {
        this.boards = boards;
        this.seats = seats;
        this.presenters = presenters;
    }

    @Override
    public String name() {
        return "board";
    }

    @Override
    public boolean allows(Person person, CallRoomEntity room) {
        try {
            CallSeats.Seat seat = seats.of(person, room.getId());
            return seat.moderator() || presenters.isOnStage(seat.roomName(), seat.identity());
        } catch (CallException e) {
            return false;
        }
    }

    @Override
    public int maxBytes() {
        return 8192;
    }

    @Override
    public Duration minInterval() {
        return Duration.ofSeconds(1);
    }

    @Override
    public boolean drawnOnTv() {
        return true;
    }

    @Override
    public Optional<JsonNode> onPost(CallRelayPost post) {
        return Optional.of(boards.accept(post));
    }
}
