package com.open.spring.mvc.calls.helpline;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallMembershipRule;
import com.open.spring.mvc.person.Person;

/**
 * A help line visit's vote on who may be in a team's call: ALLOW for the mentor while their visit to that
 * team is open, no vote otherwise. It never refuses anyone, any DENY (MentorCallAccess) still wins over it,
 * and being allowed in is not being let in: HelpLineVisitWait keeps the mentor in the lobby until a teacher is in.
 */
@Component
public class HelpLineVisitAccess implements CallMembershipRule {

    private final HelpLineVisits visits;

    public HelpLineVisitAccess(HelpLineVisits visits) {
        this.visits = visits;
    }

    @Override
    public Vote vote(Person person, CallRoomEntity room) {
        if (person == null || person.getUid() == null || room.getContextType() != CallContextType.GROUP) {
            return Vote.ABSTAIN;
        }
        long groupId;
        try {
            groupId = Long.parseLong(room.getContextKey());
        } catch (NumberFormatException e) {
            return Vote.ABSTAIN;
        }
        return visits.allows(person.getUid(), groupId) ? Vote.ALLOW : Vote.ABSTAIN;
    }
}
