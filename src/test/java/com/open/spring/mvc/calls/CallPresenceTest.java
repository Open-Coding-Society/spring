package com.open.spring.mvc.calls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

/**
 * Who is connected to each room, by Galène connection (one browser tab). One person can connect
 * twice (two tabs), so presence counts people by identity.
 */
class CallPresenceTest {

    private static final CallParticipant ADA = new CallParticipant("id-ada", "ada", Set.of("ROLE_STUDENT"));
    private static final CallParticipant NIKO = new CallParticipant("id-niko", "niko", Set.of("ROLE_STUDENT"));

    private final CallPresence presence = new CallPresence();

    private Set<String> present(String room) {
        return presence.present(room).stream().map(CallParticipant::identity).collect(Collectors.toSet());
    }

    @Test
    void joinedPeopleArePresent() {
        presence.joined("room-1", "c1", ADA);
        presence.joined("room-1", "c2", NIKO);

        assertEquals(Set.of("id-ada", "id-niko"), present("room-1"));
        assertEquals(Set.of(), present("room-2"));
        assertTrue(presence.isPresent("room-1", "id-ada"));
        assertFalse(presence.isPresent("room-2", "id-ada"));
    }

    @Test
    void duplicateJoinIsIdempotent() {
        presence.joined("room-1", "c1", ADA);
        presence.joined("room-1", "c1", ADA);

        assertEquals(1, presence.present("room-1").size());
    }

    @Test
    void sameIdentityTwoConnectionsCountsOnceUntilBothLeave() {
        presence.joined("room-1", "c1", ADA);
        presence.joined("room-1", "c2", ADA);
        assertEquals(1, presence.present("room-1").size());

        presence.left("room-1", "c1");
        assertEquals(Set.of("id-ada"), present("room-1"));

        presence.left("room-1", "c2");
        assertEquals(Set.of(), present("room-1"));
    }

    @Test
    void leftSaysWhetherTheConnectionWasCounted() {
        presence.joined("room-1", "c1", ADA);

        assertTrue(presence.left("room-1", "c1"));
        assertFalse(presence.left("room-1", "c1"));
        assertFalse(presence.left("room-1", "c-refused"));
    }

    @Test
    void theRoomsConnectionsAreListedForCatchingUp() {
        presence.joined("room-1", "c1", ADA);
        presence.joined("room-1", "c2", NIKO);

        assertEquals(Map.of("c1", ADA, "c2", NIKO), presence.connections("room-1"));
        assertEquals(Map.of(), presence.connections("room-2"));
    }

    @Test
    void aPassRemembersWhoItWasMadeFor() {
        presence.rememberPass(ADA);

        assertEquals(ADA, presence.holderOf("id-ada"));
        assertNull(presence.holderOf("id-nobody"));
    }

    @Test
    void aFinishedRoomForgetsWhoWasInIt() {
        presence.joined("room-1", "c1", ADA);
        presence.markRemoved("room-1", "id-niko");

        presence.clear("room-1");

        assertEquals(Set.of(), present("room-1"));
        assertTrue(presence.removed("room-1").isEmpty());
    }

    @Test
    void anEmptyRoomIsClearedOnlyIfNobodyCameOrWentSinceItEmptied() {
        presence.joined("room-1", "c1", ADA);
        presence.left("room-1", "c1");
        long emptied = presence.version("room-1");
        presence.markRemoved("room-1", "id-niko");
        presence.joined("room-1", "c2", ADA);
        presence.left("room-1", "c2");

        assertFalse(presence.clearIfEmptySince("room-1", emptied), "Ada came and went since");
        assertEquals(Set.of("id-niko"), presence.removed("room-1"));

        assertTrue(presence.clearIfEmptySince("room-1", presence.version("room-1")));
        assertEquals(Set.of(), presence.removed("room-1"));
    }

    @Test
    void aRoomSomeoneIsInIsNeverClearedAsEmpty() {
        presence.joined("room-1", "c1", ADA);

        assertFalse(presence.clearIfEmptySince("room-1", presence.version("room-1")));
        assertTrue(presence.isPresent("room-1", "id-ada"));
    }

    @Test
    void removalIsPerRoom() {
        presence.markRemoved("room-1", "id-ada");

        assertEquals(Set.of("id-ada"), presence.removed("room-1"));
        assertTrue(presence.removed("room-2").isEmpty());
    }

    @Test
    void aDisplaysPassIsRememberedApartFromPeoplesPasses() {
        presence.rememberDisplay("id-display");

        assertTrue(presence.isDisplay("id-display"));
        assertFalse(presence.isDisplay("id-ada"));
        assertNull(presence.holderOf("id-display"));
    }

    @Test
    void theDisplayListsScreensInTheOrderPickedAndShowsEachOnlyAfterItsAllow() {
        presence.joined("room-1", "c1", ADA);
        presence.joined("room-1", "c2", NIKO);

        assertEquals(CallPresence.Show.ASKED, presence.show("room-1", "id-ada", false, 4));
        assertEquals(CallPresence.Show.SHOWN, presence.show("room-1", "id-niko", true, 4));
        assertEquals(List.of(new CallPresence.Shown("id-ada", false), new CallPresence.Shown("id-niko", true)),
                presence.shown("room-1"));
        assertFalse(presence.isOnDisplay("room-1", "id-ada"), "asked, not allowed yet");
        assertTrue(presence.isOnDisplay("room-1", "id-niko"));
        assertEquals(List.of(), presence.shown("room-2"));

        assertTrue(presence.allow("room-1", "id-ada"));
        assertTrue(presence.isOnDisplay("room-1", "id-ada"));
        assertEquals(CallPresence.Show.SHOWN, presence.show("room-1", "id-ada", false, 4), "already allowed and still on");
    }

    @Test
    void takingAScreenOffClearsItsAllowSoShowingItAgainAsksAgain() {
        presence.joined("room-1", "c1", ADA);
        presence.show("room-1", "id-ada", false, 4);
        presence.allow("room-1", "id-ada");

        assertTrue(presence.hide("room-1", "id-ada"));
        assertFalse(presence.hide("room-1", "id-ada"), "already off");
        assertFalse(presence.isOnDisplay("room-1", "id-ada"));
        assertEquals(CallPresence.Show.ASKED, presence.show("room-1", "id-ada", false, 4));

        presence.clear("room-1");
        assertEquals(List.of(), presence.shown("room-1"), "the call ending clears the list");
    }

    @Test
    void aFullDisplayRefusesAnotherScreen() {
        presence.joined("room-1", "c1", ADA);
        presence.joined("room-1", "c2", NIKO);
        presence.show("room-1", "id-ada", false, 1);

        assertEquals(CallPresence.Show.FULL, presence.show("room-1", "id-niko", false, 1));
        assertEquals(CallPresence.Show.ASKED, presence.show("room-1", "id-ada", false, 1), "one already on keeps its place");
    }

    @Test
    void showOnlyTakesEveryOtherScreenOff() {
        presence.joined("room-1", "c1", ADA);
        presence.joined("room-1", "c2", NIKO);
        presence.show("room-1", "id-ada", true, 4);
        presence.show("room-1", "id-niko", false, 4);

        CallPresence.ShowOnly done = presence.showOnly("room-1", "id-niko", false);

        assertEquals(CallPresence.Show.ASKED, done.result());
        assertEquals(List.of("id-ada"), done.removed());
        assertEquals(List.of(new CallPresence.Shown("id-niko", false)), presence.shown("room-1"));
    }

    @Test
    void onlySomeoneAskedCanAllow() {
        presence.joined("room-1", "c1", ADA);

        assertFalse(presence.allow("room-1", "id-ada"));
        assertFalse(presence.isOnDisplay("room-1", "id-ada"));
    }

    @Test
    void aPickIsKeptOnlyForSomeoneInTheCall() {
        assertEquals(CallPresence.Show.NOT_PRESENT, presence.show("room-1", "id-ada", false, 4), "Ada isn't connected");
        assertEquals(List.of(), presence.shown("room-1"));

        // A pick that comes just after the call ended isn't kept for the room's next call.
        presence.joined("room-1", "c1", ADA);
        presence.clear("room-1");
        assertEquals(CallPresence.Show.NOT_PRESENT, presence.show("room-1", "id-ada", false, 4));
        assertEquals(List.of(), presence.shown("room-1"));
    }

    @Test
    void handsAreKeptInTheOrderTheyWentUp() {
        assertTrue(presence.raiseHand("room-1", "id-niko"));
        assertTrue(presence.raiseHand("room-1", "id-ada"));
        assertFalse(presence.raiseHand("room-1", "id-niko"), "already up");

        assertEquals(List.of("id-niko", "id-ada"), presence.hands("room-1"));
        assertTrue(presence.lowerHand("room-1", "id-niko"));
        assertEquals(List.of("id-ada"), presence.hands("room-1"));
        assertEquals(List.of("id-ada"), presence.lowerAllHands("room-1"));
        assertEquals(List.of(), presence.hands("room-1"));
    }

    @Test
    void passesThatArentPeoplesAreKeptApartAndNeverCounted() {
        presence.rememberService("id-bot", new CallPresence.Service("caption-bot", "Captions"));
        presence.rememberWatcher("id-lap", new CallPresence.Watcher("lap-screen", "Ada", Set.of("ROLE_STUDENT")));
        presence.observerJoined("room-1", "b1", "id-bot");
        presence.screenJoined("room-1", "s1", "id-lap");

        assertTrue(presence.isDevice("id-bot"));
        assertTrue(presence.isDevice("id-lap"));
        assertEquals(Set.of(), present("room-1"));
        assertEquals(Set.of("id-bot"), presence.connectedServices("room-1").keySet());
        assertEquals(Set.of("id-lap"), presence.connectedWatchers("room-1").keySet());
        assertTrue(presence.isConnected("room-1", "id-lap"));
        assertEquals("id-bot", presence.observerLeft("room-1", "b1"));
        assertEquals(Map.of(), presence.connectedServices("room-1"));
    }
}
