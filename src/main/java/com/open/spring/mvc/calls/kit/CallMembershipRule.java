package com.open.spring.mvc.calls.kit;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.person.Person;

/**
 * A vote on who may be in a call room, beside CallRoomService's own check (the group's members, the
 * DM's participants, the course's class group, and supervisors anywhere). Any DENY wins; otherwise an
 * ALLOW admits someone the check would not (a mentor on a timed visit, say); otherwise the check decides.
 * A rule never skips the safety rules: CallPolicy still decides when an admitted person may join.
 */
public interface CallMembershipRule {

    enum Vote { ALLOW, DENY, ABSTAIN }

    Vote vote(Person person, CallRoomEntity room);
}
