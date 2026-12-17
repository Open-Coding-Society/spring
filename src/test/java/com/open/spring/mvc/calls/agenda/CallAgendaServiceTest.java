package com.open.spring.mvc.calls.agenda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.kit.CallMembershipRule;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.person.Person;

/**
 * A board call's agenda: one shared timer in Spring's memory that every page and the TV read from the room
 * envelope. The team and the moderators steer it from inside the call; anyone allowed in the room reads it.
 */
class CallAgendaServiceTest {

    private static final List<CallAgendaService.Section> FOUR = List.of(
            new CallAgendaService.Section("wins", 5), new CallAgendaService.Section("blockers", 10),
            new CallAgendaService.Section("asks", 10), new CallAgendaService.Section("next-steps", 5));

    private CallTestStore store;
    private CallAgendaService agendas;
    private CallRoomEntity room;
    private Person ada;
    private Person niko;
    private Person morgan;
    private Person avery;
    private Person visitor;

    private void open(CallTestStore withStore, String purpose) {
        store = withStore;
        store.properties.setPurposes(List.of("meeting", "standup", "board"));
        ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        niko = store.person(2, "niko", "ROLE_USER", "ROLE_STUDENT");
        morgan = store.person(3, "morgan", "ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
        avery = store.person(4, "avery", "ROLE_USER", "ROLE_TEACHER");
        visitor = store.person(6, "visitor", "ROLE_USER", "ROLE_STUDENT");
        store.person(5, "stranger", "ROLE_USER", "ROLE_STUDENT");
        store.group(12, "OCS Comm and Cap", ada, niko, morgan);
        // Someone another feature lets into the room without being on the team.
        store.with((CallMembershipRule) (person, callRoom) -> "visitor".equals(person.getUid())
                ? CallMembershipRule.Vote.ALLOW : CallMembershipRule.Vote.ABSTAIN);
        agendas = new CallAgendaService(store.service, store.presence, store.tokens, store.directory, store.groups,
                store.policy, new CallAgendaProperties(), store.scheduler.clock);
        store.with(new CallAgendaSection(agendas));
        room = store.service.openFor(ada, CallContextType.GROUP, "12", purpose);
    }

    private void inCall(Person person) {
        CallParticipant participant = store.tokens.participant(person);
        store.presence.rememberPass(participant);
        if (store.mesh != null) {
            store.mesh.join(room.getRoomName(), participant.identity(),
                    store.mesh.issuePass(room.getRoomName(), participant.identity()));
        } else {
            store.media().joined(room.getRoomName(), "c-" + person.getUid(), participant.identity());
        }
    }

    private static void refused(HttpStatus status, String reason, Runnable call) {
        CallException refused = assertThrows(CallException.class, call::run);
        assertEquals(status, refused.getStatus());
        assertEquals(reason, refused.getReason());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> envelopeAgenda() {
        return (Map<String, Object>) store.directory.current(room.getRoomName()).get("agenda");
    }

    @Test
    void startRunsTheFirstSectionForItsMinutesAndEveryPageSeesIt() {
        open(new CallTestStore(), "board");
        inCall(avery);
        inCall(ada);
        Instant now = store.scheduler.clock.instant();

        Map<String, Object> agenda = agendas.start(ada, room.getId(), FOUR);

        assertEquals(true, agenda.get("running"));
        assertEquals(0, agenda.get("index"));
        assertEquals(now.plus(Duration.ofMinutes(5)).toString(), agenda.get("endsAt"));
        assertEquals(List.of(Map.of("key", "wins", "minutes", 5), Map.of("key", "blockers", "minutes", 10),
                Map.of("key", "asks", "minutes", 10), Map.of("key", "next-steps", "minutes", 5)), agenda.get("sections"));
        assertEquals(agenda, envelopeAgenda());
    }

    @Test
    void onTheMeshTheSameAgendaReachesTheRoomFrames() {
        open(CallTestStore.mesh(), "board");
        inCall(avery);
        inCall(ada);
        int before = store.meshFrames.size();

        agendas.start(ada, room.getId(), FOUR);

        assertTrue(store.meshFrames.size() > before, "starting publishes the envelope again");
        assertEquals(true, envelopeAgenda().get("running"));
    }

    @Test
    void nextMovesOnWithAFreshTimerAndTheLastNextFinishesTheAgenda() {
        open(new CallTestStore(), "board");
        inCall(avery);
        inCall(morgan);
        agendas.start(morgan, room.getId(), FOUR.subList(0, 2));
        store.scheduler.clock.advance(Duration.ofMinutes(7));
        Instant later = store.scheduler.clock.instant();

        Map<String, Object> second = agendas.next(morgan, room.getId());
        assertEquals(1, second.get("index"));
        assertEquals(later.plus(Duration.ofMinutes(10)).toString(), second.get("endsAt"));

        Map<String, Object> finished = agendas.next(morgan, room.getId());
        assertEquals(false, finished.get("running"));
        assertEquals(2, finished.get("index"));
        assertNull(finished.get("endsAt"));
        refused(HttpStatus.CONFLICT, "AGENDA_NOT_RUNNING", () -> agendas.next(morgan, room.getId()));
    }

    @Test
    void stopKeepsTheSectionItStoppedInAndNothingMovesAfter() {
        open(new CallTestStore(), "board");
        inCall(avery);
        inCall(ada);
        agendas.start(ada, room.getId(), FOUR);
        agendas.next(ada, room.getId());

        Map<String, Object> stopped = agendas.stop(avery, room.getId());

        assertEquals(false, stopped.get("running"));
        assertEquals(1, stopped.get("index"));
        assertNull(stopped.get("endsAt"));
        assertEquals(stopped, envelopeAgenda());
        refused(HttpStatus.CONFLICT, "AGENDA_NOT_RUNNING", () -> agendas.stop(ada, room.getId()));
        refused(HttpStatus.CONFLICT, "AGENDA_NOT_RUNNING", () -> agendas.next(ada, room.getId()));
    }

    @Test
    void onlyABoardCallHasAnAgenda() {
        open(new CallTestStore(), "meeting");
        inCall(avery);
        inCall(ada);

        refused(HttpStatus.CONFLICT, "NOT_A_BOARD_CALL", () -> agendas.start(ada, room.getId(), FOUR));
        refused(HttpStatus.CONFLICT, "NOT_A_BOARD_CALL", () -> agendas.read(ada, room.getId()));
        assertFalse(store.directory.current(room.getRoomName()).containsKey("agenda"));
    }

    @Test
    void theTeamAndModeratorsSteerItFromInsideTheCallAndAnyoneAllowedInReadsIt() {
        open(new CallTestStore(), "board");
        inCall(avery);
        inCall(niko);
        inCall(visitor);

        refused(HttpStatus.FORBIDDEN, "NOT_IN_CALL", () -> agendas.start(ada, room.getId(), FOUR));
        refused(HttpStatus.FORBIDDEN, "NOT_ON_THE_TEAM", () -> agendas.start(visitor, room.getId(), FOUR));
        refused(HttpStatus.FORBIDDEN, "NOT_A_MEMBER",
                () -> agendas.read(store.people.findByUid("stranger"), room.getId()));

        agendas.start(avery, room.getId(), FOUR);
        agendas.next(niko, room.getId());

        // Ada is not in the call yet, but she may read where the team is.
        assertEquals(1, agendas.read(ada, room.getId()).get("index"));
    }

    @Test
    void aListOutsideTheLimitsIsRefused() {
        open(new CallTestStore(), "board");
        inCall(avery);
        inCall(ada);
        List<CallAgendaService.Section> nine = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            nine.add(new CallAgendaService.Section("part-" + i, 2));
        }

        for (List<CallAgendaService.Section> bad : List.of(
                List.<CallAgendaService.Section>of(),
                nine,
                List.of(new CallAgendaService.Section("wins", 0)),
                List.of(new CallAgendaService.Section("wins", 31)),
                List.of(new CallAgendaService.Section("Wins!", 5)),
                List.of(new CallAgendaService.Section("wins", 5), new CallAgendaService.Section("wins", 3)))) {
            refused(HttpStatus.BAD_REQUEST, "BAD_AGENDA", () -> agendas.start(ada, room.getId(), bad));
        }
        refused(HttpStatus.BAD_REQUEST, "BAD_AGENDA", () -> agendas.start(ada, room.getId(), null));
        assertEquals(Optional.empty(), agendas.agendaOf(room.getRoomName()));
    }

    @Test
    void theLimitsAreSettings() {
        CallAgendaProperties limits = new CallAgendaProperties();
        assertEquals(8, limits.getMaxSections());
        assertEquals(30, limits.getMaxMinutes());
        limits.setMaxSections(2);
        limits.setMaxMinutes(3);

        open(new CallTestStore(), "board");
        agendas = new CallAgendaService(store.service, store.presence, store.tokens, store.directory, store.groups,
                store.policy, limits, store.scheduler.clock);
        inCall(avery);
        inCall(ada);

        refused(HttpStatus.BAD_REQUEST, "BAD_AGENDA", () -> agendas.start(ada, room.getId(), FOUR.subList(0, 3)));
        refused(HttpStatus.BAD_REQUEST, "BAD_AGENDA",
                () -> agendas.start(ada, room.getId(), List.of(new CallAgendaService.Section("wins", 4))));
        assertEquals(true, agendas.start(ada, room.getId(), List.of(new CallAgendaService.Section("wins", 3))).get("running"));
    }

    @Test
    void theCallEndingClearsItAndAnIdleBoardRoomReadsAsNotStarted() {
        open(new CallTestStore(), "board");
        inCall(avery);
        inCall(ada);
        agendas.start(ada, room.getId(), FOUR);

        agendas.ended(new CallEnded(room, store.scheduler.clock.instant().minus(Duration.ofMinutes(30)),
                store.scheduler.clock.instant(), List.of()));

        assertEquals(Optional.empty(), agendas.agendaOf(room.getRoomName()));
        Map<String, Object> idle = agendas.read(ada, room.getId());
        assertEquals(false, idle.get("running"));
        assertEquals(List.of(), idle.get("sections"));
        assertEquals(0, idle.get("index"));
        assertNull(idle.get("endsAt"));
    }
}
