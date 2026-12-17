package com.open.spring.mvc.calls.pairing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallState;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;
import com.open.spring.mvc.person.Person;

/**
 * What a paired TV asks every few seconds: its room, what is on the room display and each feature's
 * section. A TV on a classroom wall is seen by everyone in the room, so no student's name is on it
 * unless a supervisor is in the call. TVs poll every calls.feed.min-poll-seconds plus up to half a
 * second of jitter; one 250 ms early is fine, one sooner is told to slow down.
 */
class CallDisplayFeedHttpTest {

    private static final String ORIGIN = "http://localhost:4500";
    private static final ObjectMapper JSON = new ObjectMapper();

    private CallTestStore store;
    private PairingTestStore pairing;
    private MockMvc mvc;
    private Person teacher;
    private Person ada;
    private String adaId;
    private String key;
    private CallRoomEntity room;

    /** A section that remembers whether each feed said a supervisor was in. */
    private record Board(List<Boolean> asked) implements CallDisplayFeedSection {
        @Override
        public String name() {
            return "board";
        }

        @Override
        public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
            asked.add(supervisorPresent);
            return Optional.of(Map.of("text", "Quiz at 10"));
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        use(new CallTestStore());
    }

    private void use(CallTestStore calls) throws Exception {
        store = calls;
        pairing = new PairingTestStore(store);
        mvc = pairing.mvc();
        ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        teacher = store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        store.group(12, "Binary Beasts", ada, teacher);
        JsonNode tv = read(mvc.perform(page(post("/api/calls/displays/codes"))).andExpect(status().isOk()));
        key = tv.get("deviceKey").asText();
        mvc.perform(page(post("/api/calls/displays/claim")).principal(CallTestStore.login(teacher))
                .content("{\"code\":\"" + tv.get("code").asText() + "\",\"contextType\":\"GROUP\",\"contextKey\":\"12\","
                        + "\"name\":\"Room 210 TV\"}"))
                .andExpect(status().isOk());
        room = store.rooms.findByContextTypeAndContextKey(CallContextType.GROUP, "12").orElseThrow();
        room.setState(CallState.LIVE);
        adaId = CallTestStore.identityOf("ada");
        CallParticipant adaInCall = new CallParticipant(adaId, "ada", Set.of("ROLE_STUDENT"));
        store.presence.rememberPass(adaInCall);
        store.presence.joined(room.getRoomName(), "c-ada", adaInCall);
    }

    private static MockHttpServletRequestBuilder page(MockHttpServletRequestBuilder request) {
        return request.header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON);
    }

    private ResultActions feed(String body) throws Exception {
        return mvc.perform(page(post("/api/calls/displays/feed")).header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                .content(body));
    }

    private ResultActions feed() throws Exception {
        return feed("{\"status\":\"idle\",\"soundBlocked\":false,\"version\":\"1.4.0\"}");
    }

    private static JsonNode read(ResultActions result) throws Exception {
        return JSON.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private void teacherJoins() {
        CallParticipant mort = new CallParticipant(CallTestStore.identityOf("mort"), "mort", Set.of("ROLE_TEACHER"));
        store.presence.rememberPass(mort);
        store.presence.joined(room.getRoomName(), "c-mort", mort);
    }

    private void adasScreenIsShown() {
        store.presence.show(room.getRoomName(), adaId, false, 4);
        store.presence.allow(room.getRoomName(), adaId);
    }

    @Test
    void theFeedSaysWhatThePairedTvShows() throws Exception {
        JsonNode feed = read(feed().andExpect(status().isOk()));

        assertEquals(store.scheduler.clock.instant().toString(), feed.get("serverTime").asText());
        assertTrue(feed.get("features").isObject());
        assertEquals("Room 210 TV", feed.get("screen").get("name").asText());
        assertEquals("2026-11-23T00:00:00Z", feed.get("screen").get("expiresAt").asText());
        assertEquals(room.getId().longValue(), feed.get("room").get("id").asLong());
        assertEquals("Binary Beasts", feed.get("room").get("name").asText());
        assertEquals("GROUP", feed.get("room").get("contextType").asText());
        assertTrue(feed.get("room").get("live").asBoolean());
        assertEquals("galene", feed.get("room").get("media").asText());
        assertEquals(4, feed.get("display").get("max").asInt());
        assertEquals("ASK_FIRST", feed.get("display").get("consent").asText());
        assertTrue(feed.get("sections").isObject());
        assertTrue(feed.get("pollAgainAt").isNull());
    }

    @Test
    void noStudentsNameReachesTheTvUntilASupervisorIsInTheCall() throws Exception {
        List<Boolean> asked = new ArrayList<>();
        store.with(new Board(asked));
        adasScreenIsShown();

        String alone = feed().andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        JsonNode shown = JSON.readTree(alone).get("display").get("shown").get(0);
        assertEquals(adaId, shown.get("identity").asText());
        assertTrue(shown.get("name").isNull());
        assertFalse(alone.contains("\"ada\""), alone);
        teacherJoins();
        store.scheduler.advance(Duration.ofSeconds(5));
        feed().andExpect(jsonPath("$.display.shown[0].name").value("ada"));
        assertEquals(List.of(false, true), asked);
    }

    @Test
    void eachFeaturesSectionGoesInWithinItsSizeAndAFailingOneIsLeftOut() throws Exception {
        store.with(new Board(new ArrayList<>()));
        store.with(new CallDisplayFeedSection() {
            @Override
            public String name() {
                return "broken";
            }

            @Override
            public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
                throw new IllegalStateException("down");
            }
        });
        store.with(new CallDisplayFeedSection() {
            @Override
            public String name() {
                return "huge";
            }

            @Override
            public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
                return Optional.of("x".repeat(5000));
            }
        });
        store.with(new CallDisplayFeedSection() {
            @Override
            public String name() {
                return "quiet";
            }

            @Override
            public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
                return Optional.empty();
            }
        });

        JsonNode sections = read(feed().andExpect(status().isOk())).get("sections");

        assertEquals("Quiz at 10", sections.get("board").get("text").asText());
        assertEquals(List.of("board"), fieldNames(sections));
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    @Test
    void aTvPollsEveryFewSecondsWithJitterAndNoFaster() throws Exception {
        feed().andExpect(status().isOk());

        store.scheduler.advance(Duration.ofMillis(4700));
        feed().andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.reason").value("SLOW_DOWN"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "1"));
        store.scheduler.advance(Duration.ofMillis(50));
        feed().andExpect(status().isOk());
        store.scheduler.advance(Duration.ofMillis(5500));
        feed().andExpect(status().isOk());
    }

    @Test
    void theOneExtraPollAtPollAgainAtIsAccepted() throws Exception {
        feed().andExpect(status().isOk());
        store.scheduler.advance(Duration.ofSeconds(1));
        Instant beat = pairing.beats.schedule(room.getRoomName());
        store.scheduler.advance(Duration.ofSeconds(4));

        JsonNode feed = read(feed().andExpect(status().isOk()));

        Instant again = Instant.parse(feed.get("pollAgainAt").asText());
        assertEquals(beat.minusSeconds(1), again);
        store.scheduler.clock.advance(Duration.between(store.scheduler.clock.instant(), again));
        feed().andExpect(status().isOk());
        feed().andExpect(status().isTooManyRequests());
    }

    @Test
    void anExtraPollWhenARegularOneIsDueLeavesTheTvItsNextRegularPoll() throws Exception {
        pairing.beats.schedule(room.getRoomName());
        store.scheduler.advance(Duration.ofMillis(600));
        JsonNode feed = read(feed().andExpect(status().isOk()));
        Instant again = Instant.parse(feed.get("pollAgainAt").asText());
        store.scheduler.advance(Duration.ofMillis(4800));
        pairing.beats.schedule(room.getRoomName()); // a second beat, so the extra poll's answer names a newer pollAgainAt
        store.scheduler.clock.advance(Duration.between(store.scheduler.clock.instant(), again));

        feed().andExpect(status().isOk()); // the extra, when the TV's regular poll is also due

        store.scheduler.advance(Duration.ofMillis(300));
        feed().andExpect(status().isOk()); // the TV's regular poll, 5.2 s after its last one
    }

    @Test
    void theTvsLastStatusIsKeptForTheTeachersList() throws Exception {
        feed("{\"status\":\"showing\",\"soundBlocked\":true,\"version\":\"2.1\"}").andExpect(status().isOk());

        JsonNode list = read(mvc.perform(page(get("/api/calls/displays")).principal(CallTestStore.login(teacher)))
                .andExpect(status().isOk()));

        JsonNode last = list.get("screens").get(0).get("lastStatus");
        assertEquals("showing", last.get("status").asText());
        assertTrue(last.get("soundBlocked").asBoolean());
        assertEquals("2.1", last.get("version").asText());
        assertEquals(store.scheduler.clock.instant().toString(), last.get("at").asText());
    }

    @Test
    void aReportTheTvCantSendIsRefused() throws Exception {
        feed("{\"status\":\"dancing\"}").andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("invalid_body"));
        feed("{\"status\":\"idle\",\"version\":\"" + "9".repeat(41) + "\"}").andExpect(status().isBadRequest());
        feed("{\"status\":\"idle\",\"version\":\"1.0 beta\"}").andExpect(status().isBadRequest());
        feed("{}").andExpect(status().isBadRequest());
    }

    @Test
    void theTeachersPageLearnsThatTheRoomTvIsOn() throws Exception {
        clearInvocations(store.galene);

        feed().andExpect(status().isOk());

        verify(store.galene, atLeastOnce()).publish(eq(room.getRoomName()), any());
        @SuppressWarnings("unchecked")
        Map<String, Object> display = (Map<String, Object>) store.directory.current(room.getRoomName()).get("display");
        assertTrue(((List<?>) display.get("destinations")).contains("room-tv"));
    }

    @Test
    void aTvWaitingForItsCodeToBeTypedHasNoFeedYet() throws Exception {
        String waiting = read(mvc.perform(page(post("/api/calls/displays/codes"))).andExpect(status().isOk()))
                .get("deviceKey").asText();

        mvc.perform(page(post("/api/calls/displays/feed")).header(HttpHeaders.AUTHORIZATION, "Bearer " + waiting)
                .content("{\"status\":\"idle\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("NOT_PAIRED_YET"));
    }

    @Test
    void onAMeshCallTheFeedWorksTheSame() throws Exception {
        use(CallTestStore.mesh());
        adasScreenIsShown();

        feed().andExpect(status().isOk())
                .andExpect(jsonPath("$.room.media").value("mesh"))
                .andExpect(jsonPath("$.display.shown[0].identity").value(adaId));
    }
}
