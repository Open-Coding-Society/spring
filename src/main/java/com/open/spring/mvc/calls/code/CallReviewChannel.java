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

/** The relay's review channel: anyone in the call notes a line of the walkthrough, at most one note in 2 seconds. */
@Component
public class CallReviewChannel implements CallRelayChannel {

    private final CallReviews reviews;
    private final CallSeats seats;

    public CallReviewChannel(CallReviews reviews, CallSeats seats) {
        this.reviews = reviews;
        this.seats = seats;
    }

    @Override
    public String name() {
        return "review";
    }

    @Override
    public boolean allows(com.open.spring.mvc.person.Person person, CallRoomEntity room) {
        try {
            return seats.of(person, room.getId()).inCall();
        } catch (CallException e) {
            return false;
        }
    }

    @Override
    public int maxBytes() {
        return 2048;
    }

    @Override
    public Duration minInterval() {
        return Duration.ofSeconds(2);
    }

    @Override
    public Optional<JsonNode> onPost(CallRelayPost post) {
        return Optional.of(reviews.accept(post));
    }
}
