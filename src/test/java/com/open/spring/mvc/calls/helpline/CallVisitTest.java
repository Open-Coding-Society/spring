package com.open.spring.mvc.calls.helpline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallDecision;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.kit.CallMembershipRule;
import com.open.spring.mvc.person.Person;

/**
 * POST /api/calls/help-line/requests/{id}/visit: a team's own mentor answers its help line request. The
 * request leaves the line, a chat line in the team's chat says the mentor is coming, and a visit opens for
 * calls.mentors.visit-minutes (at most calls.mentors.max-visits at once). The visit's vote is an ALLOW that
 * a DENY still beats, and being let in still waits for a teacher (HelpLineVisitWait), even in an empty call, on
 * Galene and on the mesh alike.
 */
class CallVisitTest {

    private static ResultActions visit(HelpLineFixture line, String uid, String requestId) throws Exception {
        return line.mvc.perform(post("/api/calls/help-line/requests/" + requestId + "/visit")
                .contentType(MediaType.APPLICATION_JSON)
                .principal(CallTestStore.login(line.calls.people.findByUid(uid)))
                .header("Origin", "http://localhost:4500").header("X-Origin", "client"));
    }

    private static CallParticipant inCall(HelpLineFixture line, CallRoomEntity room, String uid) {
        CallParticipant participant = line.calls.tokens.participant(line.calls.people.findByUid(uid));
        line.calls.presence.rememberPass(participant);
        if (line.calls.mesh != null) {
            line.calls.mesh.join(room.getRoomName(), participant.identity(),
                    line.calls.mesh.issuePass(room.getRoomName(), participant.identity()));
        } else {
            line.calls.connections.joined(room.getRoomName(), "c-" + uid, participant.identity());
        }
        return participant;
    }

    @Test
    void theTeamsMentorAnswersAndTheRequestLeavesTheLine() throws Exception {
        try (HelpLineFixture line = new HelpLineFixture(new CallTestStore())) {
            String request = line.ask("callstudent1", "csa", 3, "NORMAL");
            long ticket = line.link(request, 12);

            visit(line, "callmentor", request).andExpect(status().isOk())
                    .andExpect(jsonPath("$.ticket").value(ticket))
                    .andExpect(jsonPath("$.groupId").value(12))
                    .andExpect(jsonPath("$.team").value("OCS Comm and Cap"))
                    .andExpect(jsonPath("$.expiresAt").value("2026-11-22T12:20:00Z"))
                    .andExpect(jsonPath("$.teacherHere").value(false));

            assertEquals(0, line.service.queue(line.calls.people.findByUid("callteacher"), "csa").get("waiting"));
            verify(line.calls.groupChats).publishMessage(eq(12L), argThat(text -> text.contains("#" + ticket)), isNull(),
                    argThat(identity -> "callmentor".equals(identity.getUid())));
            line.mvc.perform(get("/api/calls/help-line/queue").param("course", "csa")
                    .principal(CallTestStore.login(line.calls.people.findByUid("callmentor")))
                    .header("Origin", "http://localhost:4500").header("X-Origin", "client"))
                    .andExpect(jsonPath("$.visits[0].ticket").value(ticket))
                    .andExpect(jsonPath("$.visits[0].team").value("OCS Comm and Cap"))
                    .andExpect(jsonPath("$.visits[0].expiresAt").value("2026-11-22T12:20:00Z"));
        }
    }

    @Test
    void everyRefusalSaysWhy() throws Exception {
        try (HelpLineFixture line = new HelpLineFixture(new CallTestStore())) {
            String request = line.ask("callstudent1", "csa", 3, "NORMAL");
            line.link(request, 12);
            String individual = line.ask("callstudent2", "csa", 3, "NORMAL");

            visit(line, "callstudent2", request).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MENTOR"));
            visit(line, "callteacher", request).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MENTOR"));
            visit(line, "callmentor2", request).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_YOUR_TEAM"));
            visit(line, "callmentor", individual).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.reason").value("NOT_A_TEAM_REQUEST"));
            visit(line, "callmentor", request).andExpect(status().isOk());
            visit(line, "callmentor", request).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("ALREADY_VISITED"));
            verify(line.calls.groupChats, never()).publishMessage(eq(13L), anyString(), any(), any());
        }
    }

    @Test
    void oneVisitAtATimeUntilItsMinutesRunOut() throws Exception {
        try (HelpLineFixture line = new HelpLineFixture(new CallTestStore())) {
            String comet = line.ask("callstudent1", "csa", 3, "NORMAL");
            String jarvis = line.ask("callstudent3", "csa", 2, "NORMAL");
            line.link(comet, 12);
            line.link(jarvis, 13);

            visit(line, "callmentor", comet).andExpect(status().isOk());
            visit(line, "callmentor", jarvis).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.reason").value("TOO_MANY_VISITS"));

            line.calls.scheduler.clock.advance(Duration.ofMinutes(21));
            visit(line, "callmentor", jarvis).andExpect(status().isOk());
        }
    }

    @Test
    void theVisitVotesAllowForThatTeamsRoomUntilItEnds() throws Exception {
        try (HelpLineFixture line = new HelpLineFixture(new CallTestStore())) {
            String request = line.ask("callstudent1", "csa", 3, "NORMAL");
            line.link(request, 12);
            Person mentor = line.calls.people.findByUid("callmentor");
            CallRoomEntity comet = line.calls.service.openFor(line.calls.people.findByUid("callstudent1"),
                    CallContextType.GROUP, "12", null);
            CallRoomEntity jarvis = line.calls.service.openFor(line.calls.people.findByUid("callstudent3"),
                    CallContextType.GROUP, "13", null);
            assertEquals(CallMembershipRule.Vote.ABSTAIN, line.access.vote(mentor, comet));

            visit(line, "callmentor", request).andExpect(status().isOk());

            assertEquals(CallMembershipRule.Vote.ALLOW, line.access.vote(mentor, comet));
            assertEquals(CallMembershipRule.Vote.ABSTAIN, line.access.vote(mentor, jarvis));
            assertEquals(CallMembershipRule.Vote.ABSTAIN, line.access.vote(line.calls.people.findByUid("callmentor2"), comet));
            line.calls.scheduler.clock.advance(Duration.ofMinutes(20));
            assertEquals(CallMembershipRule.Vote.ABSTAIN, line.access.vote(mentor, comet));
        }
    }

    @Test
    void aDenyStillWinsOverAVisit() {
        try (HelpLineFixture line = new HelpLineFixture(new CallTestStore())) {
            Person outsider = line.calls.people.findByUid("callmentor2");
            CallRoomEntity comet = line.calls.service.openFor(line.calls.people.findByUid("callstudent1"),
                    CallContextType.GROUP, "12", null);
            line.visits.open("callmentor2", 12L, line.now().plus(Duration.ofMinutes(20)));

            assertEquals(CallMembershipRule.Vote.ALLOW, line.access.vote(outsider, comet));
            assertFalse(line.calls.service.canJoin(outsider, comet), "MentorCallAccess's DENY beats the visit");
        }
    }

    @Test
    void aVisitingMentorStillWaitsForATeacherOnBothTransports() throws Exception {
        for (CallTestStore transport : HelpLineFixture.transports()) {
            try (HelpLineFixture line = new HelpLineFixture(transport)) {
                String request = line.ask("callstudent1", "csa", 3, "NORMAL");
                line.link(request, 12);
                CallRoomEntity comet = line.calls.service.openFor(line.calls.people.findByUid("callstudent1"),
                        CallContextType.GROUP, "12", null);
                inCall(line, comet, "callstudent1");
                visit(line, "callmentor", request).andExpect(status().isOk()).andExpect(jsonPath("$.teacherHere").value(false));
                CallParticipant mentor = line.calls.tokens.participant(line.calls.people.findByUid("callmentor"));

                assertTrue(line.calls.service.canJoin(line.calls.people.findByUid("callmentor"), comet));
                assertEquals(CallDecision.Outcome.WAIT, line.calls.rules.decide(comet, mentor).outcome(),
                        "no teacher yet: the lobby");
                inCall(line, comet, "callteacher");
                assertEquals(CallDecision.Outcome.ALLOW, line.calls.rules.decide(comet, mentor).outcome());
            }
        }
    }

    @Test
    void aVisitingMentorWaitsInAnEmptyCallUntilATeacherIsInOnBothTransports() throws Exception {
        for (CallTestStore transport : HelpLineFixture.transports()) {
            try (HelpLineFixture line = new HelpLineFixture(transport)) {
                String request = line.ask("callstudent1", "csa", 3, "NORMAL");
                line.link(request, 12);
                CallRoomEntity comet = line.calls.service.openFor(line.calls.people.findByUid("callmentor"),
                        CallContextType.GROUP, "12", null);
                CallParticipant mentor = line.calls.tokens.participant(line.calls.people.findByUid("callmentor"));
                assertEquals(CallDecision.Outcome.ALLOW, line.calls.rules.decide(comet, mentor).outcome(),
                        "no visit: CallPolicy lets a mentor into an empty call");

                visit(line, "callmentor", request).andExpect(status().isOk()).andExpect(jsonPath("$.teacherHere").value(false));

                CallDecision alone = line.calls.rules.decide(comet, mentor);
                assertEquals(CallDecision.Outcome.WAIT, alone.outcome(), "the visit's mentor waits even with nobody in");
                assertEquals("WAITING_FOR_SUPERVISOR", alone.reason());
                inCall(line, comet, "callteacher");
                assertEquals(CallDecision.Outcome.ALLOW, line.calls.rules.decide(comet, mentor).outcome());
            }
        }
    }

    @Test
    void aTeacherWithTheMentorRoleNeverWaitsForThemselves() {
        try (HelpLineFixture line = new HelpLineFixture(new CallTestStore())) {
            Person both = line.calls.person(9, "callteachermentor", "ROLE_USER", "ROLE_TEACHER", "ROLE_MENTOR");
            CallRoomEntity comet = line.calls.service.openFor(line.calls.people.findByUid("callstudent1"),
                    CallContextType.GROUP, "12", null);
            line.visits.open(both.getUid(), 12, line.calls.scheduler.clock.instant().plus(Duration.ofMinutes(20)));
            CallParticipant teacher = line.calls.tokens.participant(both);
            assertEquals(CallDecision.Outcome.ALLOW, line.calls.rules.decide(comet, teacher).outcome());
        }
    }

    @Test
    void aChatThatFailsNeverUndoesTheVisit() throws Exception {
        try (HelpLineFixture line = new HelpLineFixture(new CallTestStore())) {
            String request = line.ask("callstudent1", "csa", 3, "NORMAL");
            line.link(request, 12);
            org.mockito.Mockito.when(line.calls.groupChats.publishMessage(anyLong(), anyString(), any(), any()))
                    .thenThrow(new IllegalStateException("chat store down"));

            visit(line, "callmentor", request).andExpect(status().isOk());
            assertEquals(0, line.service.queue(line.calls.people.findByUid("callteacher"), "csa").get("waiting"));
        }
    }
}
