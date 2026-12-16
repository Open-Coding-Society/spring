package com.open.spring.mvc.calls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/**
 * The room envelope every page in a call reads: {v, seq, serverTime, people, hands, watchers, display,
 * and one key per feature section}, at most 16 KB, with a seq that only goes up.
 */
class CallRoomDataTest {

    private CallTestStore store;
    private String room;

    /** A feature's section, as a test adds one. */
    private record Section(String name, Object state, int maxBytes) implements CallRoomStateSection {
        @Override
        public Optional<Object> stateFor(CallRoomEntity entity) {
            if (state instanceof RuntimeException failure) {
                throw failure;
            }
            return Optional.ofNullable(state);
        }
    }

    @BeforeEach
    void setUp() {
        store = new CallTestStore();
        store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT").setName("Ada Lovelace");
        store.person(2, "niko", "ROLE_USER", "ROLE_STUDENT").setName("Niko");
        store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER").setName("Mr. Mortensen");
        room = store.rooms.save(CallRoomEntity.forContext(CallContextType.GROUP, "12", "mort")).getRoomName();
    }

    private static CallParticipant participant(String uid, String... roles) {
        return new CallParticipant(CallTestStore.identityOf(uid), uid, Set.of(roles));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> envelope() {
        ArgumentCaptor<Map<String, Object>> sent = ArgumentCaptor.forClass(Map.class);
        verify(store.galene, atLeastOnce()).publish(eq(room), sent.capture());
        return sent.getValue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> part(String key) {
        return (Map<String, Object>) envelope().get(key);
    }

    @Test
    void theEnvelopeCarriesItsVersionTheServersTimeAndASeqThatGoesUp() {
        store.presence.joined(room, "c1", participant("ada", "ROLE_STUDENT"));

        store.directory.publish(room);
        assertEquals(1, envelope().get("v"));
        assertEquals(1L, envelope().get("seq"));
        assertEquals(store.scheduler.clock.instant().toString(), envelope().get("serverTime"));

        store.scheduler.clock.advance(Duration.ofSeconds(1));
        store.directory.publish(room);
        assertEquals(2L, envelope().get("seq"));
        assertEquals(Set.of("v", "seq", "serverTime", "people", "hands", "watchers", "display"), envelope().keySet());
    }

    @Test
    void raisedHandsAreListedInTheOrderTheyWentUp() {
        store.presence.raiseHand(room, CallTestStore.identityOf("niko"));
        store.presence.raiseHand(room, CallTestStore.identityOf("ada"));

        store.directory.publish(room);

        assertEquals(List.of(CallTestStore.identityOf("niko"), CallTestStore.identityOf("ada")), envelope().get("hands"));
    }

    @Test
    void watchingStudentsAndGuestsAreCountedAndOnlyAdultsAreNamed() {
        store.presence.rememberWatcher("w-ada", new CallPresence.Watcher("lap-screen", "Ada Lovelace", Set.of("ROLE_STUDENT")));
        store.presence.rememberWatcher("w-guest", new CallPresence.Watcher("booth", "Pat", Set.of("ROLE_CALL_GUEST")));
        store.presence.rememberWatcher("w-mort", new CallPresence.Watcher("lap-screen", "Mr. Mortensen", Set.of("ROLE_TEACHER")));
        store.presence.screenJoined(room, "s1", "w-ada");
        store.presence.screenJoined(room, "s2", "w-guest");
        store.presence.screenJoined(room, "s3", "w-mort");

        store.directory.publish(room);

        Map<String, Object> watchers = part("watchers");
        assertEquals(Map.of("students", 1, "guests", 1), watchers.get("counts"));
        assertEquals(List.of(Map.of("name", "Mr. Mortensen", "role", "ROLE_TEACHER")), watchers.get("named"));
        assertFalse(envelope().toString().contains("Ada Lovelace"), "a watching student's name reaches nobody");
        assertEquals(List.of("lap-screen", "booth"), part("display").get("destinations"));
    }

    @Test
    void theDisplayListsItsScreensWithNamesAndWhoIsStillBeingAsked() {
        store.presence.joined(room, "c1", participant("ada", "ROLE_STUDENT"));
        store.presence.joined(room, "c2", participant("niko", "ROLE_STUDENT"));
        store.presence.show(room, CallTestStore.identityOf("ada"), false, 4);
        store.presence.show(room, CallTestStore.identityOf("niko"), false, 4);
        store.presence.allow(room, CallTestStore.identityOf("niko"));

        store.directory.publish(room);

        Map<String, Object> display = part("display");
        assertEquals(List.of(
                Map.of("identity", CallTestStore.identityOf("ada"), "name", "Ada Lovelace", "allowed", false),
                Map.of("identity", CallTestStore.identityOf("niko"), "name", "Niko", "allowed", true)), display.get("shown"));
        assertEquals(List.of(CallTestStore.identityOf("ada")), display.get("asking"));
        assertEquals(4, display.get("max"));
        assertEquals("ASK_FIRST", display.get("consent"));
        assertEquals(List.of(), display.get("destinations"), "no screen watches yet");
    }

    @Test
    void theRoomTvIsADestinationWhileADisplayIsConnectedOrAPairedTvsFeedIsAsking() {
        store.presence.rememberDisplay("tv-1");
        store.presence.screenJoined(room, "s1", "tv-1");
        store.directory.publish(room);
        assertEquals(List.of("room-tv"), part("display").get("destinations"));

        store.presence.screenLeft(room, "s1");
        store.presence.feedPolled(room, "tv-2", store.scheduler.clock.instant());
        store.directory.publish(room);
        assertEquals(List.of("room-tv"), part("display").get("destinations"));

        store.scheduler.clock.advance(Duration.ofMinutes(1));
        store.directory.publish(room);
        assertEquals(List.of(), part("display").get("destinations"), "a TV that stopped asking is gone");
    }

    @Test
    void eachFeaturesSectionIsAKeyOfItsOwn() {
        store.with(new Section("agenda", Map.of("step", 2), 2048))
                .with(new Section("people", Map.of("taken", true), 2048))
                .with(new Section("quiet", null, 2048))
                .with(new Section("broken", new IllegalStateException("boom"), 2048))
                .with(new Section("tooBig", "x".repeat(3000), 2048));

        store.directory.publish(room);

        assertEquals(Map.of("step", 2), envelope().get("agenda"));
        assertFalse(((Map<?, ?>) envelope().get("people")).containsKey("taken"), "a section can't take a core key");
        assertFalse(envelope().containsKey("quiet"));
        assertFalse(envelope().containsKey("broken"), "a section that fails is left out, the envelope still goes");
        assertFalse(envelope().containsKey("tooBig"), "larger than its own maxBytes");
    }

    @Test
    void anEnvelopeOver16KbLeavesOutItsLargestSectionsButNeverPeople() {
        store.presence.joined(room, "c1", participant("ada", "ROLE_STUDENT"));
        store.with(new Section("big", "a".repeat(9000), 10_000))
                .with(new Section("bigger", "b".repeat(9500), 10_000))
                .with(new Section("small", "c".repeat(100), 10_000));

        store.directory.publish(room);

        Map<String, Object> envelope = envelope();
        assertFalse(envelope.containsKey("bigger"), "the largest goes first");
        assertTrue(envelope.containsKey("big"));
        assertTrue(envelope.containsKey("small"));
        assertTrue(((Map<?, ?>) envelope.get("people")).containsKey(CallTestStore.identityOf("ada")));
        assertTrue(CallDirectory.sizeOf(envelope) <= CallDirectory.MAX_BYTES);
    }

    @Test
    void aRoomSpringHasNoRowForStillGetsItsPeopleButNoSections() {
        store.with(new Section("agenda", Map.of("step", 2), 2048));
        store.presence.joined("no-such-room", "c1", participant("ada", "ROLE_STUDENT"));

        store.directory.publish("no-such-room");

        ArgumentCaptor<Map<String, Object>> sent = ArgumentCaptor.forClass(Map.class);
        verify(store.galene).publish(eq("no-such-room"), sent.capture());
        assertNull(sent.getValue().get("agenda"));
        assertEquals(1, ((Map<?, ?>) sent.getValue().get("people")).size());
    }
}
