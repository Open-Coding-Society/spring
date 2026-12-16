package com.open.spring.mvc.calls.mentors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallMembershipRule.Vote;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.person.Person;

/** A mentor's calls are the calls of the groups Messages lets them use, and nothing else. */
class MentorCallAccessTest {

    private final MentorAccess mentors = mock(MentorAccess.class);
    private final MentorCallAccess access = new MentorCallAccess(mentors);

    private static Person person(String... roles) {
        Person person = new Person();
        person.setUid("someone");
        person.setRoles(new ArrayList<>(List.of(roles)));
        return person;
    }

    private static CallRoomEntity room(CallContextType type, String key) {
        return CallRoomEntity.forContext(type, key, "someone");
    }

    @Test
    void aGroupsCallFollowsWhatMessagesSaysAboutTheGroup() {
        Person mentor = person("ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
        when(mentors.refusesGroup(mentor, 12L)).thenReturn(false);
        when(mentors.refusesGroup(mentor, 13L)).thenReturn(true);

        assertEquals(Vote.ABSTAIN, access.vote(mentor, room(CallContextType.GROUP, "12")),
                "allowed by chat: the room's own check (membership) decides");
        assertEquals(Vote.DENY, access.vote(mentor, room(CallContextType.GROUP, "13")));
    }

    @Test
    void aDmsCallAndACoursesCallAreNeverAMentors() {
        Person mentor = person("ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");

        assertEquals(Vote.DENY, access.vote(mentor, room(CallContextType.DM, "34")));
        assertEquals(Vote.DENY, access.vote(mentor, room(CallContextType.COURSE, "CSA")));
    }

    @Test
    void anyoneWhoIsntAMentorGetsNoVoteAndNothingIsLoaded() {
        assertEquals(Vote.ABSTAIN, access.vote(person("ROLE_USER", "ROLE_STUDENT"), room(CallContextType.GROUP, "12")));
        assertEquals(Vote.ABSTAIN, access.vote(person("ROLE_USER", "ROLE_TEACHER", "ROLE_MENTOR"),
                room(CallContextType.DM, "34")), "a teacher with the mentor role is no mentor here");
        verify(mentors, never()).refusesGroup(any(), any());
    }
}
