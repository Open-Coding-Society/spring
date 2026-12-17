package com.open.spring.mvc.calls.guests;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallDecision;
import com.open.spring.mvc.calls.kit.CallJoinContext;
import com.open.spring.mvc.calls.kit.CallJoinRule;

/**
 * A guest speaker joins only on an open invite and only while a teacher is connected (WAIT
 * WAITING_FOR_SUPERVISOR), on both transports: CallRules runs it when the pass is asked for and again when
 * the page arrives in the room.
 */
@Component
public class CallGuestJoinRule implements CallJoinRule {

    private final CallGuestSpeakers speakers;

    public CallGuestJoinRule(CallGuestSpeakers speakers) {
        this.speakers = speakers;
    }

    @Override
    public Optional<CallDecision> check(CallJoinContext context) {
        return speakers.check(context);
    }
}
