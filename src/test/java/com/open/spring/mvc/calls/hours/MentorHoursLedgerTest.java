package com.open.spring.mvc.calls.hours;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.open.spring.mvc.calls.CallAttendanceEntity;
import com.open.spring.mvc.calls.CallConnectionService;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.lifecycle.CallAttendee;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.lifecycle.CallInterval;
import com.open.spring.mvc.person.Person;

/**
 * A mentor's hour is written when a call ends, from the minutes they were in while a teacher (a
 * calls.policy.supervisor-roles person) was connected too: only those minutes count, never the ones
 * alone with students, and nothing is written under mentor-hours.min-minutes.
 */
class MentorHoursLedgerTest {

    private static final Instant NOON = Instant.parse("2026-12-16T20:00:00Z");
    private static final List<String> MENTOR = List.of("ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
    private static final List<String> TEACHER = List.of("ROLE_USER", "ROLE_TEACHER");
    private static final List<String> STUDENT = List.of("ROLE_USER", "ROLE_STUDENT");

    private SingleConnectionDataSource dataSource;
    private MentorHoursStore store;
    private MentorHoursProperties properties;
    private MentorHoursLedger ledger;

    @BeforeEach
    void setUp() {
        dataSource = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        CallsProperties calls = new CallsProperties();
        calls.setEnabled(true);
        new MentorHoursTableInitializer(jdbc, calls).initialize();
        store = new MentorHoursStore(jdbc);
        properties = new MentorHoursProperties();
        CallPolicySettings policy = new CallPolicySettings();
        policy.setSupervisorRoles(List.of("ROLE_TEACHER", "ROLE_ADMIN"));
        ledger = new MentorHoursLedger(store, properties, policy);
    }

    @AfterEach
    void tearDown() {
        dataSource.destroy();
    }

    private static CallRoomEntity room(long id) {
        CallRoomEntity room = CallRoomEntity.forContext(CallContextType.GROUP, "12", "callstudent1");
        room.setId(id);
        room.setTitle("OCS Comm and Cap");
        return room;
    }

    private static CallInterval minutes(int from, int to) {
        return new CallInterval(NOON.plus(Duration.ofMinutes(from)), NOON.plus(Duration.ofMinutes(to)));
    }

    private static CallAttendee person(String uid, List<String> roles, CallInterval... intervals) {
        return new CallAttendee(uid, uid + " name", roles, List.of(intervals), 0);
    }

    private void ended(CallAttendee... attendees) {
        ledger.onCallEnded(new CallEnded(room(7), NOON, NOON.plus(Duration.ofHours(1)), List.of(attendees)));
    }

    @Test
    void onlyTheMinutesATeacherWasInCount() {
        ended(person("callmentor", MENTOR, minutes(0, 30)),
                person("callteacher", TEACHER, minutes(10, 20)),
                person("callstudent1", STUDENT, minutes(0, 30)));

        List<MentorHour> rows = store.find("callmentor", null);
        assertEquals(1, rows.size());
        assertEquals(10, rows.get(0).supervisedMinutes());
        assertEquals(MentorHour.Status.PENDING, rows.get(0).status());
        assertEquals(7L, rows.get(0).callRoomId());
        assertEquals("GROUP", rows.get(0).contextType());
        assertEquals("12", rows.get(0).contextKey());
    }

    @Test
    void twoTeachersInAtOnceCountTheSameMinuteOnce() {
        ended(person("callmentor", MENTOR, minutes(0, 30)),
                person("callteacher", TEACHER, minutes(0, 20)),
                person("calladmin", List.of("ROLE_USER", "ROLE_ADMIN"), minutes(10, 30)));

        assertEquals(30, store.find("callmentor", null).get(0).supervisedMinutes());
    }

    @Test
    void aMentorWhoLeftAndCameBackCountsBothStretches() {
        ended(person("callmentor", MENTOR, minutes(0, 5), minutes(15, 25)),
                person("callteacher", TEACHER, minutes(0, 60)));

        assertEquals(15, store.find("callmentor", null).get(0).supervisedMinutes());
    }

    @Test
    void underTheMinimumNothingIsWritten() {
        properties.setMinMinutes(5);
        ended(person("callmentor", MENTOR, minutes(0, 30)), person("callteacher", TEACHER, minutes(26, 30)));

        assertTrue(store.find(null, null).isEmpty());
    }

    @Test
    void minutesAloneWithStudentsAreNeverCounted() {
        ended(person("callmentor", MENTOR, minutes(0, 30)), person("callstudent1", STUDENT, minutes(0, 30)));

        assertTrue(store.find(null, null).isEmpty());
    }

    @Test
    void aTeacherWithTheMentorRoleHasNoMentorHours() {
        ended(person("mort", List.of("ROLE_USER", "ROLE_TEACHER", "ROLE_MENTOR"), minutes(0, 30)),
                person("callteacher", TEACHER, minutes(0, 30)));

        assertTrue(store.find(null, null).isEmpty());
    }

    @Test
    void theSameCallEndedTwiceIsWrittenOnce() {
        CallAttendee mentor = person("callmentor", MENTOR, minutes(0, 30));
        CallAttendee teacher = person("callteacher", TEACHER, minutes(0, 30));
        ended(mentor, teacher);
        ended(mentor, teacher);

        assertEquals(1, store.find(null, null).size());
    }

    @Test
    void aLedgerThatCannotWriteNeverStopsTheCall() {
        dataSource.destroy();

        assertDoesNotThrow(() -> ended(person("callmentor", MENTOR, minutes(0, 30)),
                person("callteacher", TEACHER, minutes(0, 30))));
    }

    // ---- a real call over each transport, from first join to CallEnded

    private final Map<String, String> meshConnections = new HashMap<>();

    private void join(CallTestStore calls, CallRoomEntity room, String uid) {
        CallParticipant participant = calls.tokens.participant(calls.people.findByUid(uid));
        calls.presence.rememberPass(participant);
        if (calls.mesh != null) {
            meshConnections.put(uid, calls.mesh.join(room.getRoomName(), participant.identity(),
                    calls.mesh.issuePass(room.getRoomName(), participant.identity())).connection());
        } else {
            calls.connections.joined(room.getRoomName(), "c-" + uid, participant.identity());
        }
    }

    private void leave(CallTestStore calls, CallRoomEntity room, String uid) {
        String identity = CallTestStore.identityOf(uid);
        if (calls.mesh != null) {
            calls.mesh.leave(room.getRoomName(), identity, meshConnections.remove(uid));
        } else {
            calls.connections.left(room.getRoomName(), "c-" + uid, identity);
        }
    }

    // Time passes; a mesh page says it is still there every few seconds, as the call page does.
    private void pass(CallTestStore calls, CallRoomEntity room, int seconds) {
        for (int second = 0; second < seconds; second += 5) {
            if (calls.mesh != null) {
                meshConnections.forEach((uid, connection) -> calls.mesh.beat(room.getRoomName(),
                        CallTestStore.identityOf(uid), connection));
            }
            calls.scheduler.advance(Duration.ofSeconds(5));
        }
    }

    // Attendance rows take the wall clock, so the stretches this call really had are moved to the minutes
    // the story tells (the room and every row by the same offsets) before the call ends.
    private static void tellTheMinutes(CallTestStore calls, CallRoomEntity room, Map<String, int[]> minutes) {
        Instant start = Instant.now().minus(Duration.ofMinutes(30));
        room.setStartedAt(start);
        for (CallAttendanceEntity row : calls.attendanceRows()) {
            int[] stretch = minutes.get(row.getUid());
            row.setJoinedAt(start.plus(Duration.ofMinutes(stretch[0])));
            row.setLeftAt(start.plus(Duration.ofMinutes(stretch[1])));
        }
    }

    private void aBoardCallIsLedgered(CallTestStore calls) {
        Person ada = calls.person(1, "callstudent1", "ROLE_USER", "ROLE_STUDENT");
        Person niko = calls.person(2, "callstudent2", "ROLE_USER", "ROLE_STUDENT");
        Person morgan = calls.person(3, "callmentor", "ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
        calls.person(4, "callteacher", "ROLE_USER", "ROLE_TEACHER");
        calls.group(12, "OCS Comm and Cap", ada, niko, morgan);
        CallRoomEntity room = calls.service.openFor(ada, CallContextType.GROUP, "12", null);
        MentorHoursLedger callsLedger = new MentorHoursLedger(store, properties, calls.policy);

        join(calls, room, "callteacher");
        join(calls, room, "callstudent1");
        pass(calls, room, 10);
        join(calls, room, "callmentor");
        pass(calls, room, 10);
        leave(calls, room, "callmentor");
        leave(calls, room, "callteacher");
        leave(calls, room, "callstudent1");
        tellTheMinutes(calls, room, Map.of("callteacher", new int[] {0, 14}, "callstudent1", new int[] {0, 14},
                "callmentor", new int[] {1, 13}));
        calls.scheduler.runDue();
        calls.scheduler.advance(CallConnectionService.FINISH_AFTER);

        List<CallEnded> ended = calls.published().stream().filter(CallEnded.class::isInstance).map(CallEnded.class::cast)
                .toList();
        assertEquals(1, ended.size(), "the transport ended the call");
        ended.forEach(callsLedger::onCallEnded);
        List<MentorHour> rows = store.find("callmentor", null);
        assertEquals(1, rows.size(), "one hour for the mentor, none for the others");
        assertEquals(12, rows.get(0).supervisedMinutes());
        assertEquals(room.getId(), rows.get(0).callRoomId());
        assertTrue(store.find("callteacher", null).isEmpty());
        assertTrue(store.find("callstudent1", null).isEmpty());
    }

    @Test
    void aGaleneCallIsLedgeredWhenItEnds() {
        aBoardCallIsLedgered(new CallTestStore());
    }

    @Test
    void aMeshCallIsLedgeredWhenItEnds() {
        aBoardCallIsLedgered(CallTestStore.mesh());
    }
}
