package com.open.spring.mvc.calls.kit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallScreenGroup;
import com.open.spring.mvc.calls.CallSupervisor;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.MeshRelay;
import com.open.spring.mvc.person.Person;

/**
 * A pass that isn't a person's (the caption bot, a WHIP station, a room device): in only while a
 * supervisor is connected, listed with its kind, never counted as a person or a supervisor, and sent out
 * when the last supervisor leaves, under Galène and under the mesh.
 */
class CallServiceIdentityTest {

    private static final CallServiceIdentityKind CAPTIONS = new CallServiceIdentityKind() {
        @Override
        public String kind() {
            return "caption-bot";
        }

        @Override
        public String label() {
            return "Captions";
        }
    };

    private record Call(CallTestStore store, String room, CallParticipant teacher, CallParticipant bot) {}

    private static Call call(CallTestStore store) {
        Person ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        store.group(12, "Binary Beasts", ada);
        CallRoomEntity room = store.service.openFor(ada, CallContextType.GROUP, "12", null);
        CallParticipant teacher = new CallParticipant(CallTestStore.identityOf("mort"), "mort", Set.of("ROLE_TEACHER"));
        store.presence.rememberPass(teacher);
        return new Call(store, room.getRoomName(), teacher, store.services.register(CAPTIONS, room.getRoomName()));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> people(Call call) {
        ArgumentCaptor<Map<String, Object>> sent = ArgumentCaptor.forClass(Map.class);
        verify(call.store().galene, atLeastOnce()).publish(eq(call.room()), sent.capture());
        return (Map<String, Object>) sent.getValue().get("people");
    }

    @Test
    void aServiceHasAnIdentityOfItsOwnWithNoUidAndNoRoles() {
        Call call = call(new CallTestStore());

        assertNull(call.bot().uid());
        assertEquals(Set.of(), call.bot().roles());
        assertTrue(call.store().services.isService(call.bot().identity()));
        call.store().services.forget(call.bot().identity());
        assertFalse(call.store().services.isService(call.bot().identity()));
    }

    @Test
    void aServiceWaitsForASupervisor() {
        Call call = call(new CallTestStore());

        call.store().connections.joined(call.room(), "c-bot", call.bot().identity());

        verify(call.store().galene).kickConnection(call.room(), "c-bot", CallSupervisor.WAITING_FOR_SUPERVISOR);
        assertTrue(call.store().presence.connectedServices(call.room()).isEmpty());
    }

    @Test
    void aServiceIsListedWithItsKindButIsNeverAPersonOrASupervisor() {
        Call call = call(new CallTestStore());
        CallTestStore store = call.store();
        store.connections.joined(call.room(), "c-mort", call.teacher().identity());

        store.connections.joined(call.room(), "c-bot", call.bot().identity());

        verify(store.galene, never()).kickConnection(call.room(), "c-bot", CallSupervisor.WAITING_FOR_SUPERVISOR);
        assertEquals(List.of(call.teacher()), List.copyOf(store.presence.present(call.room())));
        @SuppressWarnings("unchecked")
        Map<String, Object> bot = (Map<String, Object>) people(call).get(call.bot().identity());
        assertEquals("caption-bot", bot.get("service"));
        assertEquals("Captions", bot.get("name"));
        assertEquals(false, bot.get("supervisor"));
        assertEquals(List.of(), bot.get("roles"));
    }

    @Test
    void underGaleneAServiceLeavesWithTheLastSupervisor() {
        Call call = call(new CallTestStore());
        CallTestStore store = call.store();
        store.connections.joined(call.room(), "c-mort", call.teacher().identity());
        store.connections.joined(call.room(), "c-bot", call.bot().identity());

        store.connections.left(call.room(), "c-mort", call.teacher().identity());
        store.scheduler.runDue();

        // The mocked Galène keeps the bot connected, so each check after the leave sends it out again.
        verify(store.galene, atLeastOnce()).kick(call.room(), call.bot().identity(), CallSupervisor.WAITING_FOR_SUPERVISOR);
        verify(store.galene, atLeastOnce()).kick(CallScreenGroup.of(call.room()), call.bot().identity(),
                CallSupervisor.WAITING_FOR_SUPERVISOR);
    }

    @Test
    void underTheMeshAServiceLeavesWithTheLastSupervisor() {
        Call call = call(CallTestStore.mesh());
        CallTestStore store = call.store();
        assertThrows(CallException.class, () -> store.mesh.join(call.room(), call.bot().identity(),
                store.mesh.issuePass(call.room(), call.bot().identity())), "no supervisor yet");
        MeshRelay.Joined teacher = store.mesh.join(call.room(), call.teacher().identity(),
                store.mesh.issuePass(call.room(), call.teacher().identity()));
        MeshRelay.Joined bot = store.mesh.join(call.room(), call.bot().identity(),
                store.mesh.issuePass(call.room(), call.bot().identity()));

        store.mesh.leave(call.room(), call.teacher().identity(), teacher.connection());
        store.scheduler.runDue();

        Object last = store.meshFrames.stream()
                .filter(frame -> frame.getKey().equals(MeshRelay.TOPIC + bot.inbox()))
                .reduce((first, second) -> second).orElseThrow().getValue();
        assertEquals("kicked", ((Map<?, ?>) last).get("type"));
        assertEquals(CallSupervisor.WAITING_FOR_SUPERVISOR, ((Map<?, ?>) last).get("reason"));
    }

    @Test
    void aSupervisionSourceAddsOnlyAConnectedPersonWithASupervisorRole() {
        Call call = call(new CallTestStore());
        CallTestStore store = call.store();
        CallParticipant elsewhere = new CallParticipant(CallTestStore.identityOf("hopper"), "hopper", Set.of("ROLE_TEACHER"));
        store.with((CallSupervisionSource) room -> Set.of(call.bot(), elsewhere));
        store.connections.joined(call.room(), "c-mort", call.teacher().identity());
        store.connections.joined(call.room(), "c-bot", call.bot().identity());
        store.connections.left(call.room(), "c-mort", call.teacher().identity());
        store.scheduler.runDue();

        assertFalse(store.rules.hasSupervisor(call.room()), "a service and someone not connected are no supervisors");
        verify(store.galene, atLeastOnce()).kick(call.room(), call.bot().identity(), CallSupervisor.WAITING_FOR_SUPERVISOR);
    }
}
