package com.open.spring.mvc.capstone.matching;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import com.open.spring.mvc.groups.CapstoneMentorGroups;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonDetailsService;
import com.open.spring.mvc.person.PersonJpaRepository;

/**
 * A confirmed pair goes through the Capstone mentor approval that already exists (spring#360): the mentor's
 * request for the project, a staff approval, then the mentor added to the team's group chat, where
 * MentorAccess then lets them work with the team.
 */
class CapstoneMatchApprovalsTest {

    private static final String PROJECT = "/capstone/communication-system/";

    private final PersonDetailsService details = mock(PersonDetailsService.class);
    private final PersonJpaRepository people = mock(PersonJpaRepository.class);
    private final CapstoneMentorGroups chats = mock(CapstoneMentorGroups.class);
    private final CapstoneMatchApprovals approvals = new CapstoneMatchApprovals(details, people, chats);
    private final Person mentor = new Person();

    CapstoneMatchApprovalsTest() {
        ReflectionTestUtils.setField(mentor, "id", 3L);
        mentor.setUid("callmentor");
        mentor.setName("Morgan Mentor");
        mentor.setRoles(new ArrayList<>(Arrays.asList("ROLE_USER", "ROLE_MENTOR")));
        when(people.findByUid("callmentor")).thenReturn(mentor);
        when(details.changeCapstoneMentoring(eq("callmentor"), any())).thenAnswer(call -> {
            Function<Person, ?> change = call.getArgument(1);
            return change.apply(mentor);
        });
        doAnswer(call -> {
            mentor.approveCapstone(PROJECT, call.getArgument(2));
            return null;
        }).when(details).decideCapstoneRequest(eq(3L), eq(PROJECT), any(), eq(true));
        when(chats.addApprovedMentor(3L, PROJECT, "callteacher"))
                .thenReturn(new CapstoneMentorGroups.Outcome(CapstoneMentorGroups.Status.ADDED, "OCS Comm and Cap", null));
    }

    @Test
    void aMentorWithNoRequestIsRequestedApprovedAndAddedToTheTeamsChat() {
        MatchApprovals.Approval approval = approvals.approve("callmentor", PROJECT, "callteacher");

        assertEquals("approved", approval.status());
        assertEquals("OCS Comm and Cap", approval.group());
        assertEquals(Person.CAPSTONE_APPROVED, mentor.capstoneStatus(PROJECT));
        InOrder order = inOrder(details, chats);
        order.verify(details).changeCapstoneMentoring(eq("callmentor"), any());
        order.verify(details).decideCapstoneRequest(3L, PROJECT, "callteacher", true);
        order.verify(chats).addApprovedMentor(3L, PROJECT, "callteacher");
    }

    @Test
    void anAlreadyApprovedMentorIsOnlyMadeSureOfTheChat() {
        mentor.requestCapstone(PROJECT);
        mentor.approveCapstone(PROJECT, "calladmin");
        when(chats.addApprovedMentor(3L, PROJECT, "callteacher"))
                .thenReturn(new CapstoneMentorGroups.Outcome(CapstoneMentorGroups.Status.ALREADY_IN, "OCS Comm and Cap", null));

        assertEquals("already", approvals.approve("callmentor", PROJECT, "callteacher").status());
        verify(details, never()).decideCapstoneRequest(any(), any(), any(), eq(true));
    }

    @Test
    void aMentorWhoSkippedTheProjectIsNotApproved() {
        mentor.skipCapstone(PROJECT);

        MatchApprovals.Approval approval = approvals.approve("callmentor", PROJECT, "callteacher");

        assertEquals("refused", approval.status());
        verify(chats, never()).addApprovedMentor(any(), any(), any());
    }
}
