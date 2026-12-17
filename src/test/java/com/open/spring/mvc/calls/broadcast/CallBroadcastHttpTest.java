package com.open.spring.mvc.calls.broadcast;

import static com.open.spring.mvc.calls.broadcast.BroadcastTestStore.page;
import static com.open.spring.mvc.calls.broadcast.BroadcastTestStore.read;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.broadcast.BroadcastTestStore.Tv;
import com.open.spring.mvc.calls.pairing.SyncedBeats;
import com.open.spring.mvc.person.Person;

/**
 * A teacher's broadcasts, over HTTP as pages send them, and what the paired TVs read back from their
 * feed. A broadcast starts on a beat every TV can reach ("On air in 6"), may be cancelled until then,
 * and needs releases on file for anything with a camera, a screen or an encoder in it.
 */
class CallBroadcastHttpTest {

    private BroadcastTestStore store;
    private Person teacher;
    private Person otherTeacher;
    private Person ada;
    private Tv room101;
    private Tv hallway;

    @BeforeEach
    void setUp() throws Exception {
        use(new CallTestStore());
    }

    private void use(CallTestStore calls) throws Exception {
        store = new BroadcastTestStore(calls);
        teacher = calls.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        otherTeacher = calls.person(5, "lopez", "ROLE_USER", "ROLE_TEACHER");
        ada = calls.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        calls.group(12, "Binary Beasts", ada, teacher);
        room101 = store.pairTv(teacher, "COURSE", "CSA", "Room 101");
        hallway = store.pairTv(teacher, "GROUP", "12", "Hallway");
    }

    private Instant now() {
        return store.calls.scheduler.clock.instant();
    }

    private void advance(Duration duration) {
        store.calls.scheduler.clock.advance(duration);
    }

    private ResultActions start(Person person, String body) throws Exception {
        return store.mvc.perform(page(post("/api/calls/broadcasts")).principal(CallTestStore.login(person)).content(body));
    }

    private static String card(String title, String body) {
        return "{\"kind\":\"CARD\",\"title\":\"" + title + "\",\"card\":{\"title\":\"" + title + "\",\"body\":\"" + body
                + "\"}}";
    }

    private JsonNode overview(Person person) throws Exception {
        return read(store.mvc.perform(page(get("/api/calls/broadcasts")).principal(CallTestStore.login(person)))
                .andExpect(status().isOk()));
    }

    private ResultActions end(Person person, String id) throws Exception {
        return store.mvc.perform(page(post("/api/calls/broadcasts/" + id + "/end")).principal(CallTestStore.login(person)));
    }

    private static JsonNode broadcastIn(JsonNode feed) {
        JsonNode live = feed.path("sections").path("broadcast").path("live");
        return live.isArray() && live.size() > 0 ? live.get(0) : null;
    }

    @Test
    void broadcastsAreOffUntilTheSchoolTurnsThemOn() throws Exception {
        store.settings.setEnabled(false);
        start(teacher, card("Assembly at 10", "Gym, bring a pencil")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("BROADCASTS_OFF"));
        assertTrue(store.feed(room101, false).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString().contains("\"sections\":{}"));
    }

    @Test
    void onlyStaffBroadcast() throws Exception {
        start(ada, card("Hi", "From ada")).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_STAFF"));
        store.mvc.perform(page(get("/api/calls/broadcasts")).principal(CallTestStore.login(ada)))
                .andExpect(status().isForbidden());
    }

    @Test
    void theConsoleListsTheTeachersScreensAndWhatEachSourceNeeds() throws Exception {
        store.feed(room101, false).andExpect(status().isOk());
        advance(Duration.ofMinutes(2));
        JsonNode overview = overview(teacher);

        assertEquals(now().toString(), overview.get("serverTime").asText());
        assertEquals("galene", overview.get("media").asText());
        assertEquals(2, overview.get("screens").size());
        JsonNode first = overview.get("screens").get(0);
        JsonNode room = first.get("id").asLong() == room101.id() ? first : overview.get("screens").get(1);
        assertEquals("Room 101", room.get("name").asText());
        assertEquals("CSA", room.get("room").asText());
        assertFalse(room.get("online").asBoolean()); // its last poll was two minutes ago
        assertEquals("2026-11-22T12:00:00Z", room.get("offlineSince").asText());
        assertTrue(overview.get("sources").get("CARD").get("available").asBoolean());
        assertTrue(overview.get("sources").get("SCREEN").get("available").asBoolean());
        assertFalse(overview.get("sources").get("ENCODER").get("available").asBoolean());
        assertEquals("INGEST_OFF", overview.get("sources").get("ENCODER").get("reason").asText());
        assertEquals(40, overview.get("limits").get("titleLength").asInt());
        assertEquals(90, overview.get("limits").get("cardLength").asInt());
        assertEquals(2, overview.get("limits").get("cancelBeforeSeconds").asInt());
    }

    @Test
    void aCardStartsOnABeatEveryTvCanReachAndTheTvsConfirmItASecondBefore() throws Exception {
        store.feed(room101, false).andExpect(status().isOk());
        Instant began = now();
        JsonNode started = read(start(teacher, card("Assembly at 10", "Gym, bring a pencil")).andExpect(status().isOk()));
        JsonNode broadcast = started.get("broadcast");

        Instant startsAt = Instant.parse(broadcast.get("startsAt").asText());
        assertEquals(began.plusSeconds(5).plus(SyncedBeats.MAX_JITTER).plus(SyncedBeats.LEAD), startsAt); // "On air in 6"
        assertEquals(startsAt.minusSeconds(2).toString(), broadcast.get("cancelUntil").asText());
        assertEquals(startsAt.plus(Duration.ofMinutes(60)).toString(), broadcast.get("endsAt").asText());
        assertEquals("COUNTING", broadcast.get("state").asText());
        assertEquals("TEACHER", broadcast.get("band").asText());
        assertEquals(began.toString(), started.get("serverTime").asText());
        assertEquals(2, broadcast.get("screens").size()); // none listed: every screen the teacher paired

        advance(Duration.ofSeconds(5));
        JsonNode feed = read(store.feed(room101, false).andExpect(status().isOk()));
        JsonNode onTv = broadcastIn(feed);
        assertNotNull(onTv);
        assertEquals(broadcast.get("id").asText(), onTv.get("id").asText());
        assertEquals("CARD", onTv.get("kind").asText());
        assertEquals("Assembly at 10", onTv.get("card").get("title").asText());
        assertEquals("Gym, bring a pencil", onTv.get("card").get("body").asText());
        assertEquals(startsAt.toString(), onTv.get("startsAt").asText());
        assertEquals(room101.id(), onTv.get("screens").get(0).asLong());
        assertFalse(onTv.get("watch").asBoolean());
        assertEquals(startsAt.minus(SyncedBeats.LEAD).toString(), feed.get("pollAgainAt").asText());

        advance(Duration.ofMillis(500)); // the extra poll a second before the beat is allowed, and still lists it
        assertNotNull(broadcastIn(read(store.feed(room101, false).andExpect(status().isOk()))));

        advance(Duration.ofSeconds(1));
        JsonNode live = overview(teacher).get("live").get(0);
        assertEquals("LIVE", live.get("state").asText());
        JsonNode statusOfRoom101 = null;
        for (JsonNode screen : live.get("screens")) {
            if (screen.get("id").asLong() == room101.id()) {
                statusOfRoom101 = screen;
            }
        }
        assertNotNull(statusOfRoom101);
        assertEquals("SHOWING", statusOfRoom101.get("state").asText());
        assertEquals(1, live.get("showing").asInt());
    }

    @Test
    void cancellingBeforeTheBeatTakesItOffEveryTvBeforeAnyWipesIn() throws Exception {
        store.feed(room101, false).andExpect(status().isOk());
        String id = read(start(teacher, card("Assembly at 10", "Gym")).andExpect(status().isOk())).get("broadcast")
                .get("id").asText();
        advance(Duration.ofSeconds(2)); // "On air in 4"
        JsonNode cancelled = read(end(teacher, id).andExpect(status().isOk()));
        assertEquals("CANCELLED", cancelled.get("broadcast").get("state").asText());

        advance(Duration.ofMillis(3500)); // the TV's confirming poll no longer lists it
        JsonNode feed = read(store.feed(room101, false).andExpect(status().isOk()));
        assertEquals(null, broadcastIn(feed));
        assertEquals(0, overview(teacher).get("live").size());
    }

    @Test
    void endingALiveBroadcastSaysHowManyScreensShowedIt() throws Exception {
        store.feed(room101, false).andExpect(status().isOk());
        String id = read(start(teacher, card("Assembly at 10", "Gym")).andExpect(status().isOk())).get("broadcast")
                .get("id").asText();
        advance(Duration.ofSeconds(5));
        store.feed(room101, false).andExpect(status().isOk());
        advance(Duration.ofSeconds(10));
        JsonNode ended = read(end(otherTeacher, id).andExpect(status().isOk())); // any teacher may end it
        assertEquals("ENDED", ended.get("broadcast").get("state").asText());
        assertEquals(1, ended.get("broadcast").get("showing").asInt());
        advance(Duration.ofSeconds(5));
        assertEquals(null, broadcastIn(read(store.feed(room101, false).andExpect(status().isOk()))));
    }

    @ParameterizedTest
    @ValueSource(strings = { "SCREEN", "CAMERA", "ENCODER" })
    void everyMediaSourceNeedsReleasesOnFile(String kind) throws Exception {
        store.settings.setIngestGroup("ocs-ingest");
        start(teacher, "{\"kind\":\"" + kind + "\",\"title\":\"Assembly\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("RELEASES_REQUIRED"));
        start(teacher, "{\"kind\":\"" + kind + "\",\"title\":\"Assembly\",\"releasesOnFile\":false}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("RELEASES_REQUIRED"));
        start(teacher, "{\"kind\":\"" + kind + "\",\"title\":\"Assembly\",\"releasesOnFile\":true}")
                .andExpect(status().isOk());
    }

    @Test
    void aCardNeedsNoReleases() throws Exception {
        start(teacher, card("Fire drill at 2", "Line up by the door")).andExpect(status().isOk());
    }

    @Test
    void anEncoderNeedsTheIngestGroup() throws Exception {
        start(teacher, "{\"kind\":\"ENCODER\",\"title\":\"Assembly\",\"releasesOnFile\":true}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("INGEST_OFF"));
    }

    @Test
    void underMeshOnlyACardGoesOut() throws Exception {
        use(CallTestStore.mesh());
        start(teacher, "{\"kind\":\"SCREEN\",\"title\":\"Slides\",\"releasesOnFile\":true}")
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.reason").value("MEDIA_UNAVAILABLE"));
        start(teacher, "{\"kind\":\"CAMERA\",\"title\":\"Assembly\",\"releasesOnFile\":true}")
                .andExpect(status().isServiceUnavailable());
        JsonNode overview = overview(teacher);
        assertEquals("mesh", overview.get("media").asText());
        assertFalse(overview.get("sources").get("SCREEN").get("available").asBoolean());
        assertEquals("MEDIA_UNAVAILABLE", overview.get("sources").get("CAMERA").get("reason").asText());
        start(teacher, card("Assembly at 10", "Gym")).andExpect(status().isOk());
        advance(Duration.ofSeconds(5));
        assertNotNull(broadcastIn(read(store.feed(room101, false).andExpect(status().isOk()))));
    }

    @Test
    void titlesAndCardsKeepToTheirLengths() throws Exception {
        start(teacher, card("A".repeat(41), "Body")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("BAD_BROADCAST"));
        start(teacher, card("Title", "B".repeat(91))).andExpect(status().isBadRequest());
        start(teacher, "{\"kind\":\"CARD\",\"title\":\"No card\"}").andExpect(status().isBadRequest());
        start(teacher, "{\"kind\":\"RADIO\",\"title\":\"What\"}").andExpect(status().isBadRequest());
        start(teacher, card(" ", "Body")).andExpect(status().isBadRequest());
    }

    @Test
    void textStaysText() throws Exception {
        String sneaky = "<img src=x onerror=alert(1)>";
        start(teacher, card("Look", sneaky)).andExpect(status().isOk());
        advance(Duration.ofSeconds(5));
        JsonNode onTv = broadcastIn(read(store.feed(room101, false).andExpect(status().isOk())));
        assertEquals(sneaky, onTv.get("card").get("body").asText());
    }

    @Test
    void atMostFourAtOnce() throws Exception {
        for (int i = 0; i < 4; i++) {
            start(teacher, card("Card " + i, "Body")).andExpect(status().isOk());
        }
        start(teacher, card("Card 5", "Body")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("TOO_MANY_BROADCASTS"));
    }

    @Test
    void aTeacherTargetsOnlyTheirOwnScreens() throws Exception {
        Tv lopezTv = store.pairTv(otherTeacher, "COURSE", "CSP", "Room 202");
        start(teacher, "{\"kind\":\"CARD\",\"title\":\"Hi\",\"card\":{\"title\":\"Hi\",\"body\":\"There\"},\"screens\":["
                + lopezTv.id() + "]}").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("SCREEN_NOT_FOUND"));
        JsonNode started = read(start(teacher, "{\"kind\":\"CARD\",\"title\":\"Hi\",\"card\":{\"title\":\"Hi\",\"body\":\"There\"},"
                + "\"screens\":[" + hallway.id() + "]}").andExpect(status().isOk()));
        assertEquals(1, started.get("broadcast").get("screens").size());
        advance(Duration.ofSeconds(5));
        assertEquals(null, broadcastIn(read(store.feed(room101, false).andExpect(status().isOk()))));
        assertNotNull(broadcastIn(read(store.feed(hallway, false).andExpect(status().isOk()))));
    }

    @Test
    void theBroadcasterGetsAPassToPresentAndOtherTeachersDont() throws Exception {
        String id = read(start(teacher, "{\"kind\":\"CAMERA\",\"title\":\"Assembly\",\"releasesOnFile\":true,\"audio\":true}")
                .andExpect(status().isOk())).get("broadcast").get("id").asText();
        JsonNode pass = read(store.mvc.perform(page(post("/api/calls/broadcasts/" + id + "/pass"))
                .principal(CallTestStore.login(teacher))).andExpect(status().isOk()));
        assertEquals("ocs/tv-" + id, pass.get("group").asText());
        assertEquals("galene", pass.get("media").asText());
        assertTrue(pass.get("token").asText().length() > 20);
        verify(store.calls.galene, atLeastOnce()).ready("tv-" + id);
        store.mvc.perform(page(post("/api/calls/broadcasts/" + id + "/pass")).principal(CallTestStore.login(otherTeacher)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_YOURS"));
    }

    @Test
    void aTargetedTvGetsAWatchPassAndOthersDont() throws Exception {
        Tv lopezTv = store.pairTv(otherTeacher, "COURSE", "CSP", "Room 202");
        String id = read(start(teacher, "{\"kind\":\"SCREEN\",\"title\":\"Slides\",\"releasesOnFile\":true,\"screens\":["
                + room101.id() + "]}").andExpect(status().isOk())).get("broadcast").get("id").asText();
        advance(Duration.ofSeconds(5));
        JsonNode onTv = broadcastIn(read(store.feed(room101, false).andExpect(status().isOk())));
        assertTrue(onTv.get("watch").asBoolean());
        JsonNode pass = read(store.mvc.perform(page(post("/api/calls/broadcasts/watch"))
                .principal(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        "display:" + room101.id(), null, java.util.List.of()))
                .content("{\"id\":\"" + id + "\"}")).andExpect(status().isOk()));
        assertEquals("ocs/tv-" + id, pass.get("group").asText());
        store.mvc.perform(page(post("/api/calls/broadcasts/watch"))
                .principal(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        "display:" + lopezTv.id(), null, java.util.List.of()))
                .content("{\"id\":\"" + id + "\"}")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("BROADCAST_NOT_FOUND"));
    }

    @Test
    void theWatchKeyRouteTurnsAPairedTvsKeyIntoItsScreen() throws Exception {
        CallBroadcastWatchKeyRoute route = new CallBroadcastWatchKeyRoute(store.pairing.claims, store.calls.properties,
                store.settings);
        assertEquals("display:" + room101.id(), route.principalFor(room101.key()).orElseThrow());
        assertTrue(route.principalFor("not-a-key").isEmpty());
        assertTrue(route.paths().contains("/api/calls/broadcasts/watch"));
        store.settings.setEnabled(false);
        assertEquals("BROADCASTS_OFF", route.disabledReason().orElseThrow());
    }

    @Test
    void eachScreensStateReadsFromItsLastPoll() throws Exception {
        store.feed(room101, false).andExpect(status().isOk());
        store.feed(hallway, false).andExpect(status().isOk());
        start(teacher, "{\"kind\":\"CAMERA\",\"title\":\"Assembly\",\"releasesOnFile\":true,\"audio\":true}")
                .andExpect(status().isOk());
        advance(Duration.ofSeconds(5));
        store.feed(room101, true).andExpect(status().isOk()); // this TV can't play sound
        advance(Duration.ofSeconds(2));
        JsonNode live = overview(teacher).get("live").get(0);
        for (JsonNode screen : live.get("screens")) {
            if (screen.get("id").asLong() == room101.id()) {
                assertEquals("SHOWING", screen.get("state").asText());
                assertTrue(screen.get("soundBlocked").asBoolean());
            } else {
                assertEquals("STARTING", screen.get("state").asText()); // online, not polled since the beat was set
            }
        }
        advance(Duration.ofSeconds(30));
        live = overview(teacher).get("live").get(0);
        for (JsonNode screen : live.get("screens")) {
            if (screen.get("id").asLong() == hallway.id()) {
                assertEquals("OFFLINE", screen.get("state").asText());
                assertEquals("2026-11-22T12:00:00Z", screen.get("offlineSince").asText());
            }
        }
    }

    @Test
    void aMediaBroadcastEndsThirtySecondsAfterItsConsoleGoesQuiet() throws Exception {
        String id = read(start(teacher, "{\"kind\":\"SCREEN\",\"title\":\"Slides\",\"releasesOnFile\":true}")
                .andExpect(status().isOk())).get("broadcast").get("id").asText();
        advance(Duration.ofSeconds(25));
        assertEquals(1, overview(teacher).get("live").size()); // the console's poll keeps it going
        advance(Duration.ofSeconds(31));
        JsonNode overview = overview(otherTeacher); // someone else's console doesn't
        assertEquals(0, overview.get("live").size());
        JsonNode ended = overview.get("ended").get(0);
        assertEquals(id, ended.get("id").asText());
        assertEquals("SOURCE_GONE", ended.get("endedBecause").asText());
        verify(store.calls.galene).end("tv-" + id);
    }

    @Test
    void aBroadcastEndsAtItsTimeLimit() throws Exception {
        store.settings.setMaxMinutes(1);
        start(teacher, card("Quiet reading", "Ten minutes")).andExpect(status().isOk());
        advance(Duration.ofSeconds(66));
        assertEquals(1, overview(teacher).get("live").size());
        advance(Duration.ofSeconds(5));
        JsonNode overview = overview(teacher);
        assertEquals(0, overview.get("live").size());
        assertEquals("TIME_UP", overview.get("ended").get(0).get("endedBecause").asText());
        verify(store.calls.galene, never()).end(anyString());
    }

    @Test
    void anUnknownBroadcastIsNotFound() throws Exception {
        end(teacher, "AAAAAAAAAAAAAAAA").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("BROADCAST_NOT_FOUND"));
    }

    @Test
    void theTvsKeyIsNeverInTheFeed() throws Exception {
        start(teacher, card("Assembly", "Gym")).andExpect(status().isOk());
        advance(Duration.ofSeconds(5));
        String body = store.feed(room101, false).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(room101.key()));
        assertFalse(body.contains("mort")); // the band names a role, never the teacher
    }
}
