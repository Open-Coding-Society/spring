package com.open.spring.mvc.calls.stage;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.pairing.SyncedBeats;
import com.open.spring.mvc.person.Person;

/**
 * A call in group 12 for the stage's tests: a teacher (a moderator), two students in the group, one
 * student who isn't, and the stage over a CallTestStore on Galène or the mesh.
 */
final class StageTestCall {

    final CallTestStore store;
    final CallStageProperties settings = new CallStageProperties();
    final CallStageService stage;
    final CallStageSection section;
    final Person teacher;
    final Person ada;
    final Person niko;
    final Person stranger;
    final CallRoomEntity room;

    private StageTestCall(CallTestStore store) {
        this.store = store;
        teacher = store.person(1, "teacher", "ROLE_USER", "ROLE_TEACHER");
        ada = store.person(2, "ada", "ROLE_USER", "ROLE_STUDENT");
        niko = store.person(3, "niko", "ROLE_USER", "ROLE_STUDENT");
        stranger = store.person(4, "stranger", "ROLE_USER", "ROLE_STUDENT");
        store.group(12, "Binary Beasts", ada, niko);
        stage = new CallStageService(store.service, store.display, store.presence, store.directory,
                new SyncedBeats(store.properties, store.scheduler.clock), store.scheduler, store.properties,
                store.policy, settings, store.scheduler.clock);
        section = new CallStageSection(stage);
        store.with(section);
        CallStageSettings.of(settings).forEach(store::with);
        room = store.service.openFor(teacher, CallContextType.GROUP, "12", null);
    }

    static StageTestCall galene() {
        return new StageTestCall(new CallTestStore());
    }

    static StageTestCall mesh() {
        return new StageTestCall(CallTestStore.mesh());
    }

    String roomName() {
        return room.getRoomName();
    }

    long id() {
        return room.getId();
    }

    static String identity(Person person) {
        return CallTestStore.identityOf(person.getUid());
    }

    /** This person joins the call, as their page does once Spring hands out their pass. */
    void joins(Person person) {
        CallParticipant participant = new CallParticipant(identity(person), person.getUid(), Set.of("ROLE_STUDENT"));
        store.presence.rememberPass(participant);
        store.connections.joined(roomName(), "c-" + person.getUid(), participant.identity());
    }

    /** A paired TV asked the feed about this room just now. */
    void tvWatches() {
        store.presence.feedPolled(roomName(), "tv-1", store.scheduler.clock.instant());
    }

    void advance(Duration duration) {
        store.scheduler.advance(duration);
    }

    /** The calls' lifecycle events so far reach the stage, as Spring's event publisher hands them over. */
    void deliverEnded() {
        store.published().stream().filter(CallEnded.class::isInstance).map(CallEnded.class::cast)
                .forEach(stage::ended);
    }

    static CallStageService.EntryRequest team(String label, int minutes) {
        return new CallStageService.EntryRequest(null, label, null, minutes, null);
    }

    static CallStageService.EntryRequest person(Person person, String label, int minutes) {
        return new CallStageService.EntryRequest(null, label, identity(person), minutes, null);
    }

    static List<CallStageService.EntryRequest> lineup(CallStageService.EntryRequest... entries) {
        return List.of(entries);
    }
}
