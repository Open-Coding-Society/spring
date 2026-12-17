package com.open.spring.mvc.calls.quiz;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;

/**
 * The paired TV's "quiz" feed: the question at room scale with its time, how many answered, the counts
 * after the reveal and team totals at the end, with the class and call a phone plays in. A TV is seen by
 * anyone in the room, so nothing here names a student, with or without a teacher present.
 */
@Component
public class CallQuizFeedSection implements CallDisplayFeedSection {

    private final CallQuizService runs;

    public CallQuizFeedSection(CallQuizService runs) {
        this.runs = runs;
    }

    @Override
    public String name() {
        return "quiz";
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        return runs.feed(room, now);
    }
}
