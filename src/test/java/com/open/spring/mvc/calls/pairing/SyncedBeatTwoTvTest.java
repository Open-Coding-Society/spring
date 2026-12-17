package com.open.spring.mvc.calls.pairing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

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
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;
import com.open.spring.mvc.person.Person;

/**
 * A moment every TV in a room starts together (SyncedBeats): it starts after the slowest TV's next
 * poll, minPollSeconds plus the largest jitter plus a second, so two TVs at opposite ends of the jitter
 * both learn of it in time, and both ask once more a second before it starts.
 */
class SyncedBeatTwoTvTest {

    private static final String ORIGIN = "http://localhost:4500";
    private static final ObjectMapper JSON = new ObjectMapper();

    private CallTestStore store;
    private PairingTestStore pairing;
    private MockMvc mvc;
    private CallRoomEntity room;
    private final AtomicReference<Instant> beat = new AtomicReference<>();

    @BeforeEach
    void setUp() throws Exception {
        store = new CallTestStore();
        pairing = new PairingTestStore(store);
        mvc = pairing.mvc();
        Person teacher = store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        store.group(12, "Binary Beasts", teacher);
        // A feature that puts its beat in the feed, as a broadcast or a countdown would.
        store.with(new CallDisplayFeedSection() {
            @Override
            public String name() {
                return "countdown";
            }

            @Override
            public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
                return Optional.ofNullable(beat.get()).map(at -> Map.of("startsAt", at.toString()));
            }
        });
    }

    private static MockHttpServletRequestBuilder page(MockHttpServletRequestBuilder request) {
        return request.header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON);
    }

    private String pairedTv(Person teacher) throws Exception {
        JsonNode tv = JSON.readTree(mvc.perform(page(post("/api/calls/displays/codes"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        mvc.perform(page(post("/api/calls/displays/claim")).principal(CallTestStore.login(teacher))
                .content("{\"code\":\"" + tv.get("code").asText() + "\",\"contextType\":\"GROUP\",\"contextKey\":\"12\"}"))
                .andExpect(status().isOk());
        room = store.rooms.findByContextTypeAndContextKey(CallContextType.GROUP, "12").orElseThrow();
        return tv.get("deviceKey").asText();
    }

    private ResultActions feed(String key) throws Exception {
        return mvc.perform(page(post("/api/calls/displays/feed")).header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                .content("{\"status\":\"idle\"}"));
    }

    private JsonNode poll(String key) throws Exception {
        return JSON.readTree(feed(key).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private void at(Instant moment) {
        store.scheduler.clock.advance(Duration.between(store.scheduler.clock.instant(), moment));
    }

    @Test
    void aBeatStartsAfterEveryTvsNextPollWithASecondToSpare() {
        Instant now = store.scheduler.clock.instant();

        assertEquals(now.plusMillis(6500), pairing.beats.startsAt(), "5 s poll + 0.5 s jitter + 1 s");
    }

    @Test
    void twoTvsAtOppositeEndsOfTheJitterStartTheSameBeat() throws Exception {
        Person teacher = store.people.findByUid("mort");
        String early = pairedTv(teacher);
        String late = pairedTv(teacher);
        Instant t0 = store.scheduler.clock.instant();

        // The early TV polls on the second; the late one half a second after, the most jitter there is.
        poll(early);
        at(t0.plusMillis(500));
        poll(late);
        // The beat is set just after both polled, so neither has heard of it.
        at(t0.plusMillis(600));
        beat.set(pairing.beats.schedule(room.getRoomName()));
        Instant startsAt = beat.get();

        // Each TV's next poll, at the far ends of its jitter: no jitter for the early TV, all of it for the late one.
        at(t0.plusMillis(5000));
        JsonNode earlyHears = poll(early);
        at(t0.plusMillis(500 + 5500));
        JsonNode lateHears = poll(late);

        assertEquals(startsAt.toString(), earlyHears.get("sections").get("countdown").get("startsAt").asText());
        assertEquals(startsAt.toString(), lateHears.get("sections").get("countdown").get("startsAt").asText());
        assertTrue(store.scheduler.clock.instant().plusSeconds(1).compareTo(startsAt) <= 0,
                "the late TV still has a second to get ready");
        Instant again = startsAt.minusSeconds(1);
        assertEquals(again.toString(), earlyHears.get("pollAgainAt").asText());
        assertEquals(again.toString(), lateHears.get("pollAgainAt").asText());

        // Both ask once more a second before it starts, sooner than their usual poll, and are answered.
        at(again);
        assertEquals(startsAt.toString(), poll(early).get("sections").get("countdown").get("startsAt").asText());
        assertEquals(startsAt.toString(), poll(late).get("sections").get("countdown").get("startsAt").asText());
        feed(late).andExpect(status().isTooManyRequests());
    }
}
