package com.open.spring.mvc.calls.code;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/** review in the room's state: the walkthrough's latest notes, for every laptop's gutter. Never in a TV's feed. */
@Component
public class CallReviewSections implements CallRoomStateSection {

    private final CallReviews reviews;

    public CallReviewSections(CallReviews reviews) {
        this.reviews = reviews;
    }

    @Override
    public String name() {
        return "review";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return reviews.stateFor(room);
    }

    @Override
    public int maxBytes() {
        return 12288;
    }
}
