package com.open.spring.mvc.calls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.open.spring.mvc.person.Person;

/**
 * The room's people, the envelope's people key, which Spring hands every page through Galène: names, the
 * roles the rules name, who a moderator paused, whose screen is on the display, who is a supervisor, and
 * which entries are services or share-only. Galène names a person only by their identity.
 */
class CallDirectoryTest {

    private static final String ROOM = "room-1";

    private CallTestStore store;

    @BeforeEach
    void setUp() {
        store = new CallTestStore();
        store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT").setName("Ada Lovelace");
        store.person(2, "niko", "ROLE_USER", "ROLE_STUDENT").setName("Niko");
        store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER").setName("Mr. Mortensen");
    }

    private static CallParticipant participant(String uid, String... roles) {
        return new CallParticipant(CallTestStore.identityOf(uid), uid, Set.of(roles));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> published() {
        ArgumentCaptor<Map<String, Object>> envelope = ArgumentCaptor.forClass(Map.class);
        verify(store.galene, atLeastOnce()).publish(eq(ROOM), envelope.capture());
        return (Map<String, Object>) envelope.getValue().get("people");
    }

    private static Map<String, Object> entry(String name, List<String> roles, boolean paused, boolean onDisplay,
            boolean supervisor) {
        Map<String, Object> entry = new java.util.LinkedHashMap<>();
        entry.put("name", name);
        entry.put("roles", roles);
        entry.put("paused", paused);
        entry.put("onDisplay", onDisplay);
        entry.put("supervisor", supervisor);
        entry.put("service", null);
        entry.put("shareOnly", false);
        return entry;
    }

    @Test
    void everyoneConnectedIsListedOnceWithTheirNameAndTheRolesTheRulesName() {
        store.presence.joined(ROOM, "c1", participant("ada", "ROLE_USER", "ROLE_STUDENT"));
        store.presence.joined(ROOM, "c2", participant("ada", "ROLE_USER", "ROLE_STUDENT"));
        store.presence.joined(ROOM, "c3", participant("mort", "ROLE_USER", "ROLE_TEACHER"));

        store.directory.publish(ROOM);

        Map<String, Object> people = published();
        assertEquals(2, people.size());
        assertEquals(entry("Ada Lovelace", List.of("ROLE_STUDENT"), false, false, false),
                people.get(CallTestStore.identityOf("ada")));
        assertEquals(entry("Mr. Mortensen", List.of("ROLE_TEACHER"), false, false, true),
                people.get(CallTestStore.identityOf("mort")));
    }

    @Test
    void someoneAModeratorPausedStaysListedAsPaused() {
        store.presence.joined(ROOM, "c3", participant("mort", "ROLE_TEACHER"));
        store.supervisor.hold(ROOM, participant("niko", "ROLE_STUDENT"));

        store.directory.publish(ROOM);

        assertEquals(entry("Niko", List.of("ROLE_STUDENT"), true, false, false),
                published().get(CallTestStore.identityOf("niko")));
    }

    @Test
    void someoneSpringHasNoAccountForIsListedWithoutAName() {
        store.presence.joined(ROOM, "c9", participant("gone", "ROLE_STUDENT"));

        store.directory.publish(ROOM);

        assertEquals("", ((Map<?, ?>) published().get(CallTestStore.identityOf("gone"))).get("name"));
    }

    @Test
    void someoneWithNoAccountIsNamedByTheFeatureThatLetThemIn() {
        store.presence.joined(ROOM, "c7", new CallParticipant("guest-7", null, Set.of("ROLE_CALL_GUEST")));
        store.presence.joined(ROOM, "c8", new CallParticipant("guest-8", null, Set.of("ROLE_CALL_GUEST")));
        store.presence.joined(ROOM, "c1", participant("ada", "ROLE_STUDENT"));
        // a feature's name for someone with an account never replaces the account's name
        store.kit.add((com.open.spring.mvc.calls.kit.CallParticipantName) (room, identity) -> ROOM.equals(room)
                && !"guest-8".equals(identity) ? java.util.Optional.of("Dr. Rao (UCSD)") : java.util.Optional.empty());

        store.directory.publish(ROOM);

        assertEquals("Dr. Rao (UCSD)", ((Map<?, ?>) published().get("guest-7")).get("name"));
        assertEquals("", ((Map<?, ?>) published().get("guest-8")).get("name"), "no feature knows them");
        assertEquals("Ada Lovelace", ((Map<?, ?>) published().get(CallTestStore.identityOf("ada"))).get("name"));
    }

    @Test
    void uidsStayInSpring() {
        store.presence.joined(ROOM, "c1", participant("ada", "ROLE_STUDENT"));

        store.directory.publish(ROOM);

        assertEquals(Set.of("name", "roles", "paused", "onDisplay", "supervisor", "service", "shareOnly"),
                ((Map<?, ?>) published().get(CallTestStore.identityOf("ada"))).keySet());
    }

    @Test
    void onlyAScreenItsPresenterAllowedIsMarkedAsOnTheDisplay() {
        store.presence.joined(ROOM, "c1", participant("ada", "ROLE_STUDENT"));
        store.presence.joined(ROOM, "c2", participant("niko", "ROLE_STUDENT"));
        store.presence.show(ROOM, CallTestStore.identityOf("ada"), false, 4);
        store.presence.show(ROOM, CallTestStore.identityOf("niko"), false, 4);
        store.presence.allow(ROOM, CallTestStore.identityOf("niko"));

        store.directory.publish(ROOM);

        Map<String, Object> people = published();
        assertEquals(false, ((Map<?, ?>) people.get(CallTestStore.identityOf("ada"))).get("onDisplay"), "asked only");
        assertEquals(true, ((Map<?, ?>) people.get(CallTestStore.identityOf("niko"))).get("onDisplay"));
    }

    @Test
    void aServiceIsListedWithItsKindAndNeverAsAPerson() {
        store.presence.joined(ROOM, "c3", participant("mort", "ROLE_TEACHER"));
        store.presence.rememberService("id-bot", new CallPresence.Service("caption-bot", "Captions"));
        store.presence.observerJoined(ROOM, "b1", "id-bot");

        store.directory.publish(ROOM);

        Map<?, ?> bot = (Map<?, ?>) published().get("id-bot");
        assertEquals("caption-bot", bot.get("service"));
        assertEquals("Captions", bot.get("name"));
        assertEquals(false, bot.get("supervisor"));
        assertEquals(List.of(), bot.get("roles"));
    }

    @Test
    void aListBuiltBeforeAChangeNeverGoesOutAfterTheListBuiltAfterIt() throws Exception {
        store.presence.joined(ROOM, "c1", participant("ada", "ROLE_STUDENT"));
        store.presence.show(ROOM, CallTestStore.identityOf("ada"), true, 4);
        // The first list stops while it looks up Ada's name, as a slow database would.
        Person ada = store.people.findByUid("ada");
        AtomicBoolean first = new AtomicBoolean(true);
        CountDownLatch lookingUp = new CountDownLatch(1);
        CountDownLatch carryOn = new CountDownLatch(1);
        when(store.people.findByUid("ada")).thenAnswer(call -> {
            if (first.getAndSet(false)) {
                lookingUp.countDown();
                carryOn.await(5, TimeUnit.SECONDS);
            }
            return ada;
        });
        Thread before = new Thread(() -> store.directory.publish(ROOM)); // built with Ada on the display
        before.start();
        assertTrue(lookingUp.await(5, TimeUnit.SECONDS));

        // A moderator takes Ada off the display, and that list goes out while the first is still building.
        store.presence.hide(ROOM, CallTestStore.identityOf("ada"));
        Thread after = new Thread(() -> store.directory.publish(ROOM));
        after.start();
        after.join(5000);
        carryOn.countDown();
        before.join(5000);

        assertFalse(before.isAlive() || after.isAlive());
        assertEquals(false, ((Map<?, ?>) published().get(CallTestStore.identityOf("ada"))).get("onDisplay"),
                "the pages keep the list from after the change");
    }
}
