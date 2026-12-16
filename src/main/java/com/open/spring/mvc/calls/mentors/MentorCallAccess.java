package com.open.spring.mvc.calls.mentors;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallMembershipRule;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.groups.MentorRules;
import com.open.spring.mvc.person.Person;

/**
 * Where a mentor may be in a call: only where Messages lets them chat. A mentor talks with a team in
 * the team's group (MentorAccess), so the call of a group they may use is theirs too, and the call of
 * a group the rules refuse them (too few students, a class group) is not, even when they are still on
 * its member list. A DM's call and a course's call are never a mentor's: mentors have no DMs and are
 * never in a class group. Anyone who isn't a mentor (MentorRules.isMentor: a teacher or admin with
 * the mentor role is not one) gets no vote here. Being allowed in is not being let in: CallPolicy
 * still keeps a mentor waiting until a teacher is in a call with students.
 */
@Component
public class MentorCallAccess implements CallMembershipRule {

    private final MentorAccess mentors;

    public MentorCallAccess(MentorAccess mentors) {
        this.mentors = mentors;
    }

    /** DENY where the mentor rules keep this person out of the room, otherwise no vote. */
    @Override
    public Vote vote(Person person, CallRoomEntity room) {
        if (!MentorRules.isMentor(person)) {
            return Vote.ABSTAIN;
        }
        if (room.getContextType() != CallContextType.GROUP) {
            return Vote.DENY;
        }
        return mentors.refusesGroup(person, Long.valueOf(room.getContextKey())) ? Vote.DENY : Vote.ABSTAIN;
    }
}
