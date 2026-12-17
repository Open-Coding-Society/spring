package com.open.spring.mvc.calls.agenda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.groups.CapstoneGroupMap;
import com.open.spring.mvc.person.Person;

/**
 * A board call (a mentor hour) is a capstone team's own room, and its mentor goes in only while a teacher
 * is connected, even before any student is: the mentor waits in the lobby where everyone can see it.
 */
class BoardCallRuleTest {

    private CallTestStore store;

    private CallRoomEntity open(CallTestStore withStore, long group, String purpose) {
        store = withStore;
        store.properties.setPurposes(List.of("meeting", "standup", "board"));
        Person ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person niko = store.person(2, "niko", "ROLE_USER", "ROLE_STUDENT");
        Person mentor = store.person(3, "callmentor", "ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
        store.person(4, "avery", "ROLE_USER", "ROLE_TEACHER");
        store.group(12, "OCS Comm and Cap", ada, niko, mentor);
        store.group(14, "Robotics Club", ada, niko, mentor);
        store.with(new BoardCallRule(store.groups, store.policy,
                new CapstoneGroupMap("{\"/capstone/ocs-comm/\":\"OCS Comm and Cap\"}")));
        return store.service.openFor(ada, CallContextType.GROUP, String.valueOf(group), purpose);
    }

    private void inCall(CallRoomEntity room, String uid) {
        CallParticipant participant = store.tokens.participant(store.people.findByUid(uid));
        store.presence.rememberPass(participant);
        store.connections.joined(room.getRoomName(), "c-" + uid, participant.identity());
    }

    private void waits(CallRoomEntity room, String uid, HttpStatus status, String reason) {
        CallException refused = assertThrows(CallException.class,
                () -> store.tokens.tokenFor(store.people.findByUid(uid), room.getId()));
        assertEquals(status, refused.getStatus());
        assertEquals(reason, refused.getReason());
    }

    @Test
    void theMentorWaitsAloneUntilATeacherIsConnected() {
        CallRoomEntity room = open(new CallTestStore(), 12, "board");

        waits(room, "callmentor", HttpStatus.FORBIDDEN, "WAITING_FOR_SUPERVISOR");
        inCall(room, "ada");
        waits(room, "callmentor", HttpStatus.FORBIDDEN, "WAITING_FOR_SUPERVISOR");
        inCall(room, "avery");

        assertNotNull(store.tokens.tokenFor(store.people.findByUid("callmentor"), room.getId()));
    }

    @Test
    void theSameOnTheMesh() {
        CallRoomEntity room = open(CallTestStore.mesh(), 12, "board");

        waits(room, "callmentor", HttpStatus.FORBIDDEN, "WAITING_FOR_SUPERVISOR");
        CallParticipant avery = store.tokens.participant(store.people.findByUid("avery"));
        store.presence.rememberPass(avery);
        store.mesh.join(room.getRoomName(), avery.identity(), store.mesh.issuePass(room.getRoomName(), avery.identity()));

        assertNotNull(store.tokens.tokenFor(store.people.findByUid("callmentor"), room.getId()));
    }

    @Test
    void studentsAndTeachersGoStraightIn() {
        CallRoomEntity room = open(new CallTestStore(), 12, "board");

        assertNotNull(store.tokens.tokenFor(store.people.findByUid("ada"), room.getId()));
        assertNotNull(store.tokens.tokenFor(store.people.findByUid("avery"), room.getId()));
    }

    @Test
    void anOrdinaryCallLeavesAMentorAloneToCallPolicy() {
        CallRoomEntity room = open(new CallTestStore(), 12, "meeting");

        assertNotNull(store.tokens.tokenFor(store.people.findByUid("callmentor"), room.getId()));
    }

    @Test
    void aGroupThatIsNotACapstoneTeamHasNoBoardCall() {
        CallRoomEntity room = open(new CallTestStore(), 14, "board");

        waits(room, "ada", HttpStatus.FORBIDDEN, "NOT_A_BOARD_CALL");
        waits(room, "avery", HttpStatus.FORBIDDEN, "NOT_A_BOARD_CALL");
    }
}
