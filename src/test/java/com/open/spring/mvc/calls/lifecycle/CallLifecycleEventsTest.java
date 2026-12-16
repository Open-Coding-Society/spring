package com.open.spring.mvc.calls.lifecycle;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.open.spring.mvc.calls.CallAttendanceEntity;
import com.open.spring.mvc.calls.CallConnectionService;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.person.Person;

/**
 * A call's life as application events (CallStarted, CallJoined, CallLeft, CallEnded), the same under
 * Galène and the mesh, since both reach CallConnectionService through the same joins and leaves; and
 * the attendees of an ended call with their minutes, from the attendance rows.
 */
class CallLifecycleEventsTest {

    private record Call(CallTestStore store, CallRoomEntity room, CallParticipant ada, CallParticipant mort) {}

    private static Call call(CallTestStore store) {
        Person ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        store.group(12, "Binary Beasts", ada);
        CallRoomEntity room = store.service.openFor(ada, CallContextType.GROUP, "12", null);
        CallParticipant adaIn = new CallParticipant(CallTestStore.identityOf("ada"), "ada", Set.of("ROLE_USER", "ROLE_STUDENT"));
        CallParticipant mortIn = new CallParticipant(CallTestStore.identityOf("mort"), "mort", Set.of("ROLE_USER", "ROLE_TEACHER"));
        store.presence.rememberPass(adaIn);
        store.presence.rememberPass(mortIn);
        return new Call(store, room, adaIn, mortIn);
    }

    private static List<Class<?>> kinds(CallTestStore store) {
        return store.published().stream().<Class<?>>map(Object::getClass).toList();
    }

    @Test
    void aGaleneCallsLifeIsPublishedOnceEach() {
        Call call = call(new CallTestStore());
        CallTestStore store = call.store();
        String room = call.room().getRoomName();

        store.connections.joined(room, "c-ada", call.ada().identity());
        store.connections.joined(room, "c-ada-2", call.ada().identity()); // a second tab is no new arrival
        store.connections.joined(room, "c-mort", call.mort().identity());
        store.connections.left(room, "c-mort", call.mort().identity());
        store.connections.left(room, "c-ada", call.ada().identity());
        store.connections.left(room, "c-ada-2", call.ada().identity());
        store.scheduler.runDue();
        store.scheduler.advance(CallConnectionService.FINISH_AFTER);

        assertEquals(List.of(CallStarted.class, CallJoined.class, CallJoined.class, CallLeft.class, CallLeft.class,
                CallEnded.class), kinds(store));
        CallStarted started = (CallStarted) store.published().get(0);
        assertEquals("ada", started.starterUid());
        CallLeft teacherLeft = (CallLeft) store.published().get(3);
        assertEquals("mort", teacherLeft.participant().uid());
        assertEquals(0, teacherLeft.supervisorsLeft(), "no supervisor stays");
        CallEnded ended = (CallEnded) store.published().get(5);
        assertEquals(List.of("ada", "mort"), ended.attendees().stream().map(CallAttendee::uid).toList());
    }

    @Test
    void aMeshCallsLifeIsTheSame() {
        Call call = call(CallTestStore.mesh());
        CallTestStore store = call.store();
        String room = call.room().getRoomName();

        var adaPage = store.mesh.join(room, call.ada().identity(), store.mesh.issuePass(room, call.ada().identity()));
        var mortPage = store.mesh.join(room, call.mort().identity(), store.mesh.issuePass(room, call.mort().identity()));
        store.mesh.leave(room, call.mort().identity(), mortPage.connection());
        store.mesh.leave(room, call.ada().identity(), adaPage.connection());
        store.scheduler.runDue();
        store.scheduler.advance(CallConnectionService.FINISH_AFTER);

        assertEquals(List.of(CallStarted.class, CallJoined.class, CallJoined.class, CallLeft.class, CallLeft.class,
                CallEnded.class), kinds(store));
        CallLeft teacherLeft = (CallLeft) store.published().get(3);
        assertEquals("mort", teacherLeft.participant().uid());
        assertEquals(0, teacherLeft.supervisorsLeft());
        assertEquals(List.of("ada", "mort"),
                ((CallEnded) store.published().get(5)).attendees().stream().map(CallAttendee::uid).toList());
    }

    @Test
    void theAttendeesOfAnEndedCallComeWithTheirMinutes() {
        CallTestStore store = new CallTestStore();
        Call call = call(store);
        CallRoomEntity room = call.room();
        Instant start = Instant.parse("2026-12-16T17:00:00Z");
        room.setStartedAt(start);
        room.setEndedAt(start.plusSeconds(40 * 60));
        attended(store, room, call.ada(), start, start.plusSeconds(10 * 60));
        attended(store, room, call.mort(), start.plusSeconds(60), start.plusSeconds(31 * 60));
        attended(store, room, call.ada(), start.plusSeconds(20 * 60), start.plusSeconds(25 * 60 + 59));
        // From an earlier call in the same room: not this one's.
        attended(store, room, call.mort(), start.minusSeconds(3600), start.minusSeconds(3000));

        store.lifecycle.ended(room);

        CallEnded ended = assertInstanceOf(CallEnded.class, store.published().get(0));
        assertEquals(start, ended.startedAt());
        CallAttendee ada = ended.attendees().get(0);
        CallAttendee mort = ended.attendees().get(1);
        assertEquals("ada", ada.uid());
        assertEquals(15, ada.minutes(), "two stretches, 10 and 5 minutes 59 seconds");
        assertEquals(2, ada.intervals().size());
        assertEquals(Set.of("ROLE_USER", "ROLE_STUDENT"), Set.copyOf(ada.roles()));
        assertEquals(30, mort.minutes());
        assertEquals("mort", mort.name(), "the name Spring has, else the uid");
    }

    @Test
    void aListenerThatFailsNeverStopsTheCall() {
        CallTestStore store = new CallTestStore();
        Call call = call(store);
        CallLifecycle failing = new CallLifecycle(event -> {
            throw new IllegalStateException("listener down");
        }, store.attendance, store.people);

        assertDoesNotThrow(() -> failing.started(call.room(), call.ada()));
        assertDoesNotThrow(() -> failing.ended(call.room()));
    }

    private static void attended(CallTestStore store, CallRoomEntity room, CallParticipant who, Instant joined, Instant left) {
        CallAttendanceEntity row = CallAttendanceEntity.joined(room.getId(), who, joined);
        row.setLeftAt(left);
        store.attendance.save(row);
    }
}
