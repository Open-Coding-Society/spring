package com.open.spring.mvc.capstone.matching;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.groups.CapstoneMentorGroups;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonDetailsService;
import com.open.spring.mvc.person.PersonJpaRepository;

/**
 * Approves a confirmed pair the way a teacher approves a mentor's request today (spring#360): the mentor's
 * request for the project (made for them when they had none), a staff approval in one locked change, then the
 * mentor added to the project's group chat, where MentorAccess lets them work with the team. A mentor who
 * skipped or was denied the project is not approved.
 */
@Component
public class CapstoneMatchApprovals implements MatchApprovals {

    private final PersonDetailsService details;
    private final PersonJpaRepository people;
    private final CapstoneMentorGroups chats;

    public CapstoneMatchApprovals(PersonDetailsService details, PersonJpaRepository people, CapstoneMentorGroups chats) {
        this.details = details;
        this.people = people;
        this.chats = chats;
    }

    @Override
    public Approval approve(String mentorUid, String project, String staffUid) {
        Person mentor = people.findByUid(mentorUid);
        if (mentor == null) {
            return new Approval("refused", null, "The mentor could not be found.");
        }
        boolean already = Person.CAPSTONE_APPROVED.equals(mentor.capstoneStatus(project));
        if (!already) {
            try {
                details.changeCapstoneMentoring(mentorUid, person -> {
                    if (!Person.CAPSTONE_PENDING.equals(person.capstoneStatus(project))) {
                        person.requestCapstone(project);
                    }
                    return null;
                });
                details.decideCapstoneRequest(mentor.getId(), project, staffUid, true);
            } catch (IllegalArgumentException | IllegalStateException | ConcurrencyFailureException refused) {
                return new Approval("refused", null, refused.getMessage());
            }
        }
        String status = already ? "already" : "approved";
        try {
            CapstoneMentorGroups.Outcome outcome = chats.addApprovedMentor(mentor.getId(), project, staffUid);
            return new Approval(status, outcome.group(), outcome.warning());
        } catch (RuntimeException failed) {
            return new Approval(status, null, "Approved, but the mentor could not be added to the team chat. Add them in Messages.");
        }
    }
}
