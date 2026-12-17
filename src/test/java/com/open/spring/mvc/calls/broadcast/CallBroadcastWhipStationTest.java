package com.open.spring.mvc.calls.broadcast;

import static com.open.spring.mvc.calls.broadcast.BroadcastTestStore.page;
import static com.open.spring.mvc.calls.broadcast.BroadcastTestStore.read;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.open.spring.mvc.calls.CallIdentity;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallSupervisor;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.person.Person;

/**
 * An encoder (OBS, ffmpeg) sends a broadcast over WHIP into the ingest group, as a WHIP station: a
 * service identity, which leaves with the last supervisor. For a broadcast the supervisor is the
 * teacher's console: when it goes quiet the broadcast ends and the station's identity gets nobody in.
 * In a call, the same identity is sent out when no supervisor is connected (spring-kit's rule).
 */
class CallBroadcastWhipStationTest {

    private BroadcastTestStore store;
    private Person teacher;

    @BeforeEach
    void setUp() throws Exception {
        store = new BroadcastTestStore(new CallTestStore());
        store.settings.setIngestGroup("ocs-ingest");
        teacher = store.calls.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        store.pairTv(teacher, "COURSE", "CSA", "Room 101");
    }

    private static String subjectOf(String token) {
        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
        return payload.replaceAll(".*\"sub\":\"([^\"]+)\".*", "$1");
    }

    @Test
    void theEncoderGetsAWhipAddressAndAStationKeyInTheIngestGroup() throws Exception {
        String id = read(store.mvc.perform(page(post("/api/calls/broadcasts")).principal(CallTestStore.login(teacher))
                .content("{\"kind\":\"ENCODER\",\"title\":\"Assembly\",\"releasesOnFile\":true}"))
                .andExpect(status().isOk())).get("broadcast").get("id").asText();
        JsonNode key = read(store.mvc.perform(page(post("/api/calls/broadcasts/" + id + "/pass"))
                .principal(CallTestStore.login(teacher))).andExpect(status().isOk()));

        assertEquals(CallTestStore.GALENE_URL + "/group/ocs/ocs-ingest/tv-" + id + "/.whip", key.get("whipUrl").asText());
        assertEquals(60, key.get("expiresIn").asInt());
        String station = subjectOf(key.get("token").asText());
        assertEquals(CallIdentity.ofKind("whip-station", id, CallTestStore.GALENE_KEY), station);
        assertTrue(store.calls.services.isService(station));
        verify(store.calls.galene).ready("ocs-ingest/tv-" + id); // Spring is the room's operator before the station joins
    }

    @Test
    void theStationLeavesWithTheConsole() throws Exception {
        String id = read(store.mvc.perform(page(post("/api/calls/broadcasts")).principal(CallTestStore.login(teacher))
                .content("{\"kind\":\"ENCODER\",\"title\":\"Assembly\",\"releasesOnFile\":true}"))
                .andExpect(status().isOk())).get("broadcast").get("id").asText();
        String station = subjectOf(read(store.mvc.perform(page(post("/api/calls/broadcasts/" + id + "/pass"))
                .principal(CallTestStore.login(teacher)))).get("token").asText());

        store.calls.scheduler.clock.advance(Duration.ofSeconds(31));
        Person other = store.calls.person(5, "lopez", "ROLE_USER", "ROLE_TEACHER");
        JsonNode overview = read(store.mvc.perform(page(get("/api/calls/broadcasts")).principal(CallTestStore.login(other))));
        assertEquals("SOURCE_GONE", overview.get("ended").get(0).get("endedBecause").asText());
        assertFalse(store.calls.services.isService(station));
        verify(store.calls.galene).end("ocs-ingest/tv-" + id);
    }

    @Test
    void inACallTheStationLeavesWithTheLastSupervisor() {
        Person ada = store.calls.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        store.calls.group(12, "Binary Beasts", ada, teacher);
        CallRoomEntity room = store.calls.service.openFor(ada, CallContextType.GROUP, "12", null);
        CallParticipant mort = new CallParticipant(CallTestStore.identityOf("mort"), "mort", Set.of("ROLE_TEACHER"));
        store.calls.presence.rememberPass(mort);
        CallParticipant station = store.calls.services.register(new CallBroadcastStation(), "AAAAAAAAAAAAAAAA");
        store.calls.connections.joined(room.getRoomName(), "c-mort", mort.identity());
        store.calls.connections.joined(room.getRoomName(), "c-station", station.identity());

        store.calls.connections.left(room.getRoomName(), "c-mort", mort.identity());
        store.calls.scheduler.runDue();

        verify(store.calls.galene, atLeastOnce()).kick(room.getRoomName(), station.identity(),
                CallSupervisor.WAITING_FOR_SUPERVISOR);
    }
}
