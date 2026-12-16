package com.open.spring.mvc.calls;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.kit.CallJoinContext;
import com.open.spring.mvc.calls.kit.CallJoinRule;
import com.open.spring.mvc.calls.kit.CallKit;
import com.open.spring.mvc.calls.kit.CallSupervisionSource;

/**
 * The safety rules as the call services apply them: CallPolicy over the people in a room, with the
 * supervisors a CallSupervisionSource names when they are connected to it and hold a supervisor role,
 * then every CallJoinRule. A pass request, a page arriving, a resume and the supervisor's sweep all read
 * the same people through here, so they never disagree.
 */
@Component
public class CallRules {

    private static final Logger logger = LoggerFactory.getLogger(CallRules.class);

    private final CallPresence presence;
    private final CallPolicySettings policy;
    private final CallKit kit;

    public CallRules(CallPresence presence, CallPolicySettings policy, CallKit kit) {
        this.presence = presence;
        this.policy = policy;
        this.kit = kit;
    }

    /**
     * The people the rules read for this room: everyone in its call, then each supervisor a source names
     * who holds a supervisor role and is connected to the room (its call, or its screen subgroup). Anyone
     * else a source names is ignored, so a source can never stand in for a teacher who isn't there.
     */
    public List<CallParticipant> present(String room) {
        List<CallParticipant> people = new ArrayList<>(presence.present(room));
        Set<String> seen = new HashSet<>();
        people.forEach(participant -> seen.add(participant.identity()));
        for (CallSupervisionSource source : kit.supervisionSources()) {
            Set<CallParticipant> named;
            try {
                named = source.supervisors(room);
            } catch (RuntimeException e) {
                logger.warn("A supervision source failed for call room {}: {}", room, e.getMessage());
                continue;
            }
            for (CallParticipant participant : named == null ? Set.<CallParticipant>of() : named) {
                if (participant != null && CallPolicy.isSupervisor(policy, participant)
                        && presence.isConnected(room, participant.identity()) && seen.add(participant.identity())) {
                    people.add(participant);
                }
            }
        }
        return people;
    }

    /** Whether the rules count this person as a supervisor (a teacher). */
    public boolean isSupervisor(CallParticipant participant) {
        return CallPolicy.isSupervisor(policy, participant);
    }

    /** Whether a supervisor is connected to the room, by the people above. */
    public boolean hasSupervisor(String room) {
        return CallPolicy.hasSupervisor(policy, present(room));
    }

    /** Whether this person may join the room now: CallPolicy first, then every CallJoinRule. */
    public CallDecision decide(CallRoomEntity room, CallParticipant joining) {
        String roomName = room.getRoomName();
        List<CallParticipant> present = present(roomName);
        CallDecision decision = CallPolicy.decide(policy, present, joining, presence.removed(roomName));
        if (decision.outcome() != CallDecision.Outcome.ALLOW) {
            return decision;
        }
        CallJoinContext context = new CallJoinContext(room, joining, List.copyOf(present));
        for (CallJoinRule rule : kit.joinRules()) {
            Optional<CallDecision> refused = rule.check(context);
            if (refused != null && refused.isPresent() && refused.get().outcome() != CallDecision.Outcome.ALLOW) {
                return refused.get();
            }
        }
        return decision;
    }

    /** The supervised people the rules send to the lobby now (a mentor left with students and no teacher). */
    public Set<String> mustPause(String room) {
        return CallPolicy.mustPause(policy, present(room));
    }

    /** Whether this viewer may see who else is in the room (a mentor may not before a teacher is in, with students there). */
    public boolean maySeeWhoIsIn(String room, CallParticipant viewer) {
        return CallPolicy.maySeeWhoIsIn(policy, present(room), viewer);
    }
}
