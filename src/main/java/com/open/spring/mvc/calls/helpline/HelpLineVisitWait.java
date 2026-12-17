package com.open.spring.mvc.calls.helpline;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallDecision;
import com.open.spring.mvc.calls.CallDecision.Outcome;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallPolicy;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallSupervisor;
import com.open.spring.mvc.calls.kit.CallJoinContext;
import com.open.spring.mvc.calls.kit.CallJoinRule;

/**
 * A visiting mentor waits in the team call's lobby until a teacher is connected, even before any student
 * is: the visit tells the team "I'll join the team call once a teacher is in". CallPolicy alone lets a mentor
 * into an empty call (whoever comes second waits), so without this a mentor answering a ticket would sit in
 * the team's call by themselves. It holds only while that mentor's visit to the team is open; a teacher who
 * also holds the mentor role is a teacher, and every other call is left to CallPolicy.
 */
@Component
public class HelpLineVisitWait implements CallJoinRule {

    private final HelpLineVisits visits;
    private final CallPolicySettings policy;

    public HelpLineVisitWait(HelpLineVisits visits, CallPolicySettings policy) {
        this.visits = visits;
        this.policy = policy;
    }

    @Override
    public Optional<CallDecision> check(CallJoinContext context) {
        CallRoomEntity room = context.room();
        CallParticipant joining = context.joining();
        if (room.getContextType() != CallContextType.GROUP || joining.uid() == null
                || CallPolicy.isSupervisor(policy, joining)) {
            return Optional.empty();
        }
        long groupId;
        try {
            groupId = Long.parseLong(room.getContextKey());
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
        if (!visits.allows(joining.uid(), groupId) || CallPolicy.hasSupervisor(policy, context.present())) {
            return Optional.empty();
        }
        return Optional.of(CallDecision.refused(Outcome.WAIT, CallSupervisor.WAITING_FOR_SUPERVISOR));
    }
}
