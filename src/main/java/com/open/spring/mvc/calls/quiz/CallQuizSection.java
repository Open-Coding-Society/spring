package com.open.spring.mvc.calls.quiz;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/**
 * The room envelope's "quiz" section, for the call page's Quiz panel: the question on the TV (never its
 * answer before the reveal), how many answered and, at the end, team totals. Never who answered what.
 */
@Component
public class CallQuizSection implements CallRoomStateSection {

    private final CallQuizService runs;

    public CallQuizSection(CallQuizService runs) {
        this.runs = runs;
    }

    @Override
    public String name() {
        return "quiz";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return runs.roomState(room);
    }

    /** A question with code and four choices fits; the envelope leaves out larger sections first. */
    @Override
    public int maxBytes() {
        return 3072;
    }
}
