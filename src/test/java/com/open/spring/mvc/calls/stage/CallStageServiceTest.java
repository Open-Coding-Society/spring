package com.open.spring.mvc.calls.stage;

import static com.open.spring.mvc.calls.stage.StageTestCall.identity;
import static com.open.spring.mvc.calls.stage.StageTestCall.lineup;
import static com.open.spring.mvc.calls.stage.StageTestCall.person;
import static com.open.spring.mvc.calls.stage.StageTestCall.team;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.stage.CallStageService.EntryRequest;
import com.open.spring.mvc.calls.stage.CallStageService.View;

/**
 * The run of show: the lineup's limits, who is asked to put their screen on the room TV and when, the
 * slot clock, the feedback gap and the finished readout, the TV's names-free copy, and that it all goes
 * when the call ends, on Galène and on the mesh.
 */
class CallStageServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    private static HttpStatus statusOf(CallException exception) {
        return exception.getStatus();
    }

    private static Instant at(String iso) {
        return iso == null ? null : Instant.parse(iso);
    }

    private static CallException refused(Runnable action) {
        return assertThrows(CallException.class, action::run);
    }

    private static List<CallPresence.Shown> shown(StageTestCall call) {
        return call.store.presence.shown(call.roomName());
    }

    private static View view(StageTestCall call) {
        return call.stage.view(call.teacher, call.id()).stage();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> tv(StageTestCall call) {
        Optional<Object> feed = call.section.feedFor(call.room, call.store.scheduler.clock.instant(), true);
        return feed.map(value -> JSON.convertValue(value, Map.class)).orElse(null);
    }

    // ---- the lineup ----

    @Test
    void aModeratorSavesALineupAndEveryEntryGetsAnIdAndItsMinutes() {
        StageTestCall call = StageTestCall.galene();

        View saved = call.stage.lineup(call.teacher, call.id(),
                lineup(team("Team Comet", 4), new EntryRequest(null, "Team Nova", null, null, null))).stage();

        assertEquals(2, saved.lineup().size());
        assertEquals("Team Comet", saved.lineup().get(0).label());
        assertEquals(4, saved.lineup().get(0).minutes());
        assertEquals(5, saved.lineup().get(1).minutes(), "no minutes means calls.stage.slot-seconds");
        assertNotNull(saved.lineup().get(0).id());
        assertFalse(saved.lineup().get(0).id().equals(saved.lineup().get(1).id()));
        assertEquals(-1, saved.current());
    }

    @Test
    void aLineupLongerThanTheLimitIsRefusedAsFull() {
        StageTestCall call = StageTestCall.galene();
        call.settings.setMaxLineup(3);
        List<EntryRequest> four = lineup(team("A", 1), team("B", 1), team("C", 1), team("D", 1));

        CallException full = refused(() -> call.stage.lineup(call.teacher, call.id(), four));

        assertEquals(HttpStatus.BAD_REQUEST, statusOf(full));
        assertEquals("LINEUP_TOO_LONG", full.getReason());
    }

    @Test
    void anEntryWithNoNameNoPersonOddMinutesOrAnOutsideLinkIsABadBody() {
        StageTestCall call = StageTestCall.galene();
        List<List<EntryRequest>> bad = List.of(
                lineup(new EntryRequest(null, "  ", null, 3, null)),
                lineup(team("Team Comet", 0)),
                lineup(team("Team Comet", 61)),
                lineup(new EntryRequest(null, "Team Comet", "not an identity!", 3, null)),
                lineup(new EntryRequest(null, "Team Comet", null, 3, "https://evil.example/")),
                lineup(new EntryRequest(null, "Team Comet", null, 3, "//evil.example/")),
                lineup(new EntryRequest(null, "Team Comet", null, 3, "/events/../admin")),
                lineup(new EntryRequest(null, "x".repeat(61), null, 3, null)));

        for (List<EntryRequest> entries : bad) {
            CallException refused = refused(() -> call.stage.lineup(call.teacher, call.id(), entries));
            assertEquals("invalid_body", refused.getReason(), entries.toString());
        }
        assertEquals("invalid_body", refused(() -> call.stage.lineup(call.teacher, call.id(), null)).getReason());
    }

    @Test
    void aPersonWithNoTeamNameIsAnEntryAndATypedLabelKeepsItsWords() {
        StageTestCall call = StageTestCall.galene();

        View saved = call.stage.lineup(call.teacher, call.id(), lineup(
                new EntryRequest(null, null, identity(call.ada), 2, null),
                team("<img src=x onerror=alert(1)>", 2))).stage();

        assertNull(saved.lineup().get(0).label());
        assertEquals(identity(call.ada), saved.lineup().get(0).identity());
        assertEquals("<img src=x onerror=alert(1)>", saved.lineup().get(1).label(), "the pages draw it as text");
    }

    @Test
    void onlyAModeratorChangesTheStageAndOnlyPeopleInTheRoomReadIt() {
        StageTestCall call = StageTestCall.galene();

        CallException student = refused(() -> call.stage.lineup(call.ada, call.id(), lineup(team("A", 1))));
        CallException studentAct = refused(() -> call.stage.act(call.ada, call.id(), "next"));
        CallException stranger = refused(() -> call.stage.view(call.stranger, call.id()));

        assertEquals(HttpStatus.FORBIDDEN, statusOf(student));
        assertEquals("NOT_A_MODERATOR", student.getReason());
        assertEquals("NOT_A_MODERATOR", studentAct.getReason());
        assertEquals("NOT_A_MEMBER", stranger.getReason());
        assertFalse(call.stage.view(call.ada, call.id()).canRun());
        assertTrue(call.stage.view(call.teacher, call.id()).canRun());
        assertNull(call.stage.view(call.ada, call.id()).stage(), "no lineup yet");
    }

    @Test
    void everyAnswerCarriesSpringsTimeSoAPhoneCanTimeTheSlotByIt() {
        StageTestCall call = StageTestCall.galene();
        String now = call.store.scheduler.clock.instant().toString();

        assertEquals(now, call.stage.view(call.ada, call.id()).serverTime());
        assertEquals(now, call.stage.lineup(call.teacher, call.id(), lineup(team("Team Comet", 4))).serverTime());
        assertEquals(now, call.stage.act(call.teacher, call.id(), "start").serverTime());
        assertEquals(now, call.stage.act(call.teacher, call.id(), "clear").serverTime());
    }

    @Test
    void anUnknownActionIsNotFound() {
        StageTestCall call = StageTestCall.galene();

        CallException unknown = refused(() -> call.stage.act(call.teacher, call.id(), "jump"));

        assertEquals(HttpStatus.NOT_FOUND, statusOf(unknown));
        assertEquals("UNKNOWN_ACTION", unknown.getReason());
    }

    // ---- running the show ----

    @Test
    void startNextPreviousAndBlankNeedAShowThatHasStarted() {
        StageTestCall call = StageTestCall.galene();

        assertEquals("NOT_ON_STAGE", refused(() -> call.stage.act(call.teacher, call.id(), "start")).getReason());
        call.stage.lineup(call.teacher, call.id(), lineup(team("Team Comet", 1)));
        for (String action : List.of("next", "previous", "blank")) {
            CallException notYet = refused(() -> call.stage.act(call.teacher, call.id(), action));
            assertEquals(HttpStatus.CONFLICT, statusOf(notYet), action);
            assertEquals("NOT_ON_STAGE", notYet.getReason(), action);
        }
    }

    @Test
    void withNoTvWatchingASlotStartsAtOnceAndRunsItsMinutes() {
        StageTestCall call = StageTestCall.galene();
        Instant now = call.store.scheduler.clock.instant();
        call.stage.lineup(call.teacher, call.id(), lineup(team("Team Comet", 3), team("Team Nova", 2)));

        View started = call.stage.act(call.teacher, call.id(), "start").stage();

        assertEquals(0, started.current());
        assertEquals(now, at(started.startedAt()));
        assertEquals(now.plus(Duration.ofMinutes(3)), at(started.endsAt()));
        assertEquals(now, at(started.startsAt()));
    }

    @Test
    void withATvWatchingEveryChangeStartsOnTheSyncedBeat() {
        StageTestCall call = StageTestCall.galene();
        Instant now = call.store.scheduler.clock.instant();
        call.tvWatches();
        call.stage.lineup(call.teacher, call.id(), lineup(team("Team Comet", 3)));

        View started = call.stage.act(call.teacher, call.id(), "start").stage();

        Instant beat = now.plusSeconds(5).plus(SyncedBeatsLead.JITTER_AND_LEAD);
        assertEquals(beat, at(started.startsAt()), "the slowest TV's next poll, half a second of jitter and a second to get ready");
        assertEquals(beat, at(started.startedAt()));
        assertEquals(beat.plus(Duration.ofMinutes(3)), at(started.endsAt()));
    }

    @Test
    void puttingAPresenterOnStageAsksThemOnGaleneAndTheirScreenWaitsForShowIt() {
        StageTestCall call = StageTestCall.galene();
        call.joins(call.ada);
        call.joins(call.niko);
        call.stage.lineup(call.teacher, call.id(), lineup(person(call.ada, "Team Comet", 2), person(call.niko, "Team Nova", 2)));

        call.stage.act(call.teacher, call.id(), "start");

        assertEquals(List.of(new CallPresence.Shown(identity(call.ada), false)), shown(call), "asked, not shown");
        call.store.presence.allow(call.roomName(), identity(call.ada));
        assertTrue(call.store.presence.isOnDisplay(call.roomName(), identity(call.ada)));

        call.stage.act(call.teacher, call.id(), "next");

        assertEquals(List.of(new CallPresence.Shown(identity(call.niko), false)), shown(call),
                "Ada's screen came off and Niko is asked");
    }

    @Test
    void everyReShowAsksAgain() {
        StageTestCall call = StageTestCall.galene();
        call.joins(call.ada);
        call.stage.lineup(call.teacher, call.id(), lineup(person(call.ada, "Team Comet", 2)));
        call.stage.act(call.teacher, call.id(), "start");
        call.store.presence.allow(call.roomName(), identity(call.ada));

        assertTrue(call.stage.act(call.teacher, call.id(), "blank").stage().blank());
        assertEquals(List.of(), shown(call), "a blank TV takes the screen off and clears the Allow");

        assertFalse(call.stage.act(call.teacher, call.id(), "blank").stage().blank());
        assertEquals(List.of(new CallPresence.Shown(identity(call.ada), false)), shown(call), "asked again");
    }

    @Test
    void onTheMeshNobodyIsAskedBecauseNoScreenCanReachTheTv() {
        StageTestCall call = StageTestCall.mesh();
        call.joins(call.ada);
        call.stage.lineup(call.teacher, call.id(), lineup(person(call.ada, "Team Comet", 2)));

        View started = call.stage.act(call.teacher, call.id(), "start").stage();

        assertEquals(0, started.current());
        assertEquals(List.of(), shown(call));
        assertNotNull(tv(call), "the TV still shows the team and the timer");
    }

    @Test
    void aPresenterIsAskedOnlyWhenTheirSlotStarts() {
        StageTestCall call = StageTestCall.galene();
        call.joins(call.ada);
        call.tvWatches();
        call.stage.lineup(call.teacher, call.id(), lineup(person(call.ada, "Team Comet", 2)));

        call.stage.act(call.teacher, call.id(), "start");

        assertEquals(List.of(), shown(call), "the TVs switch on the beat; nobody is asked before it");
        call.advance(Duration.ofSeconds(7));
        assertEquals(List.of(new CallPresence.Shown(identity(call.ada), false)), shown(call));
    }

    @Test
    void anAskThatComesDueAfterTheShowMovedOnIsDropped() {
        StageTestCall call = StageTestCall.galene();
        call.joins(call.ada);
        call.joins(call.niko);
        call.tvWatches();
        call.stage.lineup(call.teacher, call.id(), lineup(person(call.ada, "Team Comet", 2), person(call.niko, "Team Nova", 2)));
        call.stage.act(call.teacher, call.id(), "start");
        call.stage.act(call.teacher, call.id(), "clear");

        call.advance(Duration.ofSeconds(30));

        assertEquals(List.of(), shown(call));
    }

    // ---- next, previous, the feedback gap and the end ----

    @Test
    void nextAfterASlotWithAFeedbackPageLeavesThirtySecondsBeforeTheNextSlot() {
        StageTestCall call = StageTestCall.galene();
        call.stage.lineup(call.teacher, call.id(), lineup(
                new EntryRequest(null, "Team Comet", null, 2, "/capstone/comet/"), team("Team Nova", 3)));
        call.stage.act(call.teacher, call.id(), "start");
        call.advance(Duration.ofSeconds(90));
        Instant now = call.store.scheduler.clock.instant();

        View next = call.stage.act(call.teacher, call.id(), "next").stage();

        assertEquals(1, next.current());
        assertEquals(now, at(next.feedback().from()));
        assertEquals(now.plusSeconds(30), at(next.feedback().until()));
        assertEquals(next.lineup().get(0).id(), next.feedback().entry());
        assertEquals(now.plusSeconds(30), at(next.startedAt()), "Team Nova's slot starts when the QR goes");
        assertEquals(now.plusSeconds(30).plus(Duration.ofMinutes(3)), at(next.endsAt()));

        View skipped = call.stage.act(call.teacher, call.id(), "next").stage();

        assertEquals(1, skipped.current(), "Next during the gap starts the slot now instead of moving on");
        assertEquals(now, at(skipped.startedAt()));
        assertEquals(now, at(skipped.feedback().until()));
    }

    @Test
    void previousRestartsTheSlotBeforeAndIsANoOpOnTheFirst() {
        StageTestCall call = StageTestCall.galene();
        call.stage.lineup(call.teacher, call.id(), lineup(team("Team Comet", 2), team("Team Nova", 2)));
        call.stage.act(call.teacher, call.id(), "start");

        assertEquals(0, call.stage.act(call.teacher, call.id(), "previous").stage().current());
        call.stage.act(call.teacher, call.id(), "next");
        call.advance(Duration.ofSeconds(10));
        Instant now = call.store.scheduler.clock.instant();

        View back = call.stage.act(call.teacher, call.id(), "previous").stage();

        assertEquals(0, back.current());
        assertEquals(now, at(back.startedAt()));
        assertNull(back.feedback());
    }

    @Test
    void theLastNextFinishesTheShowWithItsReadoutForSixtySeconds() {
        StageTestCall call = StageTestCall.galene();
        call.stage.lineup(call.teacher, call.id(), lineup(team("Team Comet", 2), team("Team Nova", 1)));
        call.stage.act(call.teacher, call.id(), "start");
        call.advance(Duration.ofSeconds(150));
        call.stage.act(call.teacher, call.id(), "next");
        call.advance(Duration.ofSeconds(50));
        Instant now = call.store.scheduler.clock.instant();

        View done = call.stage.act(call.teacher, call.id(), "next").stage();

        assertEquals(2, done.current());
        assertNull(at(done.startedAt()));
        assertEquals(2, done.finished().slots());
        assertEquals(180, done.finished().plannedSeconds());
        assertEquals(200, done.finished().ranSeconds(), "20 seconds over in all");
        assertEquals(now, at(done.finished().from()));
        assertEquals(now.plusSeconds(60), at(done.finished().until()));
        assertEquals(2, call.stage.act(call.teacher, call.id(), "next").stage().current(), "Next at the end stays at the end");

        call.advance(Duration.ofSeconds(59));
        assertNotNull(tv(call));
        call.advance(Duration.ofSeconds(2));
        assertNull(tv(call), "then the TV goes back to its board");

        View again = call.stage.act(call.teacher, call.id(), "previous").stage();
        assertEquals(1, again.current(), "Previous from the end puts the last slot back on");
        assertNull(again.finished());
    }

    @Test
    void whenTheLastSlotHadAFeedbackPageTheReadoutComesAfterTheQr() {
        StageTestCall call = StageTestCall.galene();
        call.stage.lineup(call.teacher, call.id(), lineup(new EntryRequest(null, "Team Comet", null, 2, "/capstone/comet/")));
        call.stage.act(call.teacher, call.id(), "start");
        Instant now = call.store.scheduler.clock.instant();

        View done = call.stage.act(call.teacher, call.id(), "next").stage();

        assertEquals(now.plusSeconds(30), at(done.feedback().until()));
        assertEquals(now.plusSeconds(30), at(done.finished().from()));
        assertEquals(now.plusSeconds(90), at(done.finished().until()));
    }

    // ---- changing the lineup while it runs ----

    @Test
    void aNewLineupKeepsThePersonOnNowAndTheirSlot() {
        StageTestCall call = StageTestCall.galene();
        View first = call.stage.lineup(call.teacher, call.id(), lineup(team("Team Comet", 2), team("Team Nova", 2))).stage();
        call.stage.act(call.teacher, call.id(), "start");
        View running = call.stage.act(call.teacher, call.id(), "next").stage();
        String nova = first.lineup().get(1).id();
        List<EntryRequest> reordered = new ArrayList<>();
        reordered.add(new EntryRequest(nova, "Team Nova", null, 4, null));
        reordered.add(new EntryRequest(first.lineup().get(0).id(), "Team Comet", null, 2, null));
        reordered.add(team("Team Vega", 2));

        View after = call.stage.lineup(call.teacher, call.id(), reordered).stage();

        assertEquals(0, after.current(), "Team Nova moved up and is still on");
        assertEquals(at(running.startedAt()), at(after.startedAt()));
        assertEquals(at(running.startedAt()).plus(Duration.ofMinutes(4)), at(after.endsAt()), "more minutes push the end out");
    }

    @Test
    void removingThePersonOnNowStopsTheShowAndTakesTheirScreenOff() {
        StageTestCall call = StageTestCall.galene();
        call.joins(call.ada);
        call.stage.lineup(call.teacher, call.id(), lineup(person(call.ada, "Team Comet", 2), team("Team Nova", 2)));
        call.stage.act(call.teacher, call.id(), "start");
        call.store.presence.allow(call.roomName(), identity(call.ada));

        View after = call.stage.lineup(call.teacher, call.id(), lineup(team("Team Nova", 2))).stage();

        assertEquals(-1, after.current());
        assertEquals(List.of(), shown(call));
    }

    // ---- clearing and the end of the call ----

    @Test
    void clearEmptiesTheStageAndTakesThePresenterOff() {
        StageTestCall call = StageTestCall.galene();
        call.joins(call.ada);
        call.stage.lineup(call.teacher, call.id(), lineup(person(call.ada, "Team Comet", 2)));
        call.stage.act(call.teacher, call.id(), "start");

        assertNull(call.stage.act(call.teacher, call.id(), "clear").stage());
        assertEquals(List.of(), shown(call));
        assertTrue(call.section.stateFor(call.room).isEmpty());
    }

    @Test
    void theStageIsClearedWhenTheCallEndsOnBothMedia() {
        for (StageTestCall call : List.of(StageTestCall.galene(), StageTestCall.mesh())) {
            call.joins(call.ada);
            call.stage.lineup(call.teacher, call.id(), lineup(person(call.ada, "Team Comet", 2)));
            call.stage.act(call.teacher, call.id(), "start");

            call.store.moderation.end(call.teacher, call.id());
            call.store.scheduler.runDue();
            call.deliverEnded();

            assertTrue(call.section.stateFor(call.room).isEmpty(), call.store.properties.getMedia());
            assertNull(call.stage.view(call.teacher, call.id()).stage());
        }
    }

    // ---- what the pages and the TV read ----

    @Test
    void theRoomSectionIsTheViewAndChangesPublishTheEnvelope() {
        StageTestCall call = StageTestCall.galene();
        call.stage.lineup(call.teacher, call.id(), lineup(person(call.ada, "Team Comet", 2)));

        Map<String, Object> envelope = call.store.directory.current(call.roomName());

        assertTrue(envelope.containsKey("stage"));
        View section = (View) call.section.stateFor(call.room).orElseThrow();
        assertEquals(identity(call.ada), section.lineup().get(0).identity(), "people in the call see who presents");
    }

    @Test
    void theTvGetsLabelsAndPositionsButNeverAnIdentityOrAName() throws Exception {
        StageTestCall call = StageTestCall.galene();
        call.joins(call.ada);
        call.stage.lineup(call.teacher, call.id(), lineup(
                new EntryRequest(null, null, identity(call.ada), 2, "/capstone/comet/"), team("Team Nova", 3)));
        assertNull(tv(call), "nothing for the TV before the show starts");

        call.stage.act(call.teacher, call.id(), "start");
        Map<String, Object> feed = tv(call);
        String text = JSON.writeValueAsString(feed);

        assertFalse(text.contains(identity(call.ada)));
        assertFalse(text.contains("\"ada\""));
        @SuppressWarnings("unchecked")
        Map<String, Object> now = (Map<String, Object>) feed.get("now");
        @SuppressWarnings("unchecked")
        Map<String, Object> next = (Map<String, Object>) feed.get("next");
        assertNull(now.get("label"), "a person with no team name is a position on the TV");
        assertEquals(1, now.get("position"));
        assertEquals("Team Nova", next.get("label"));
        assertEquals(2, feed.get("total"));
    }

    @Test
    void theTvFeedbackNamesTheTeamAndThePageButNotWhoGivesFeedback() {
        StageTestCall call = StageTestCall.galene();
        call.stage.lineup(call.teacher, call.id(), lineup(
                new EntryRequest(null, "Team Comet", null, 2, "/capstone/comet/"), team("Team Nova", 3)));
        call.stage.act(call.teacher, call.id(), "start");
        call.stage.act(call.teacher, call.id(), "next");

        @SuppressWarnings("unchecked")
        Map<String, Object> feedback = (Map<String, Object>) tv(call).get("feedback");

        assertEquals("Team Comet", feedback.get("label"));
        assertEquals("/capstone/comet/", feedback.get("topic"));
        assertEquals(1, feedback.get("position"));
        call.advance(Duration.ofSeconds(31));
        assertNull(tv(call).get("feedback"), "the QR goes after thirty seconds");
    }

    @Test
    void theSettingsPagesReadAreTheStageOnes() {
        CallStageProperties settings = new CallStageProperties();
        settings.setFeedbackAudience(CallStageProperties.FeedbackAudience.GUESTS);

        Map<String, Object> values = new java.util.LinkedHashMap<>();
        CallStageSettings.of(settings).forEach(setting -> values.put(setting.key(), setting.value()));

        assertEquals(Map.of("stage.slot-seconds", 300, "stage.max-lineup", 40, "stage.feedback-guests", true), values);
        assertEquals(CallStageProperties.FeedbackAudience.SIGNED_IN, new CallStageProperties().getFeedbackAudience());
    }

    /** SyncedBeats' wait after the slowest poll: its jitter and its lead. */
    private static final class SyncedBeatsLead {
        static final Duration JITTER_AND_LEAD = com.open.spring.mvc.calls.pairing.SyncedBeats.MAX_JITTER
                .plus(com.open.spring.mvc.calls.pairing.SyncedBeats.LEAD);
    }
}
