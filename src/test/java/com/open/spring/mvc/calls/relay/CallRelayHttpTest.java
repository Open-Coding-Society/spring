package com.open.spring.mvc.calls.relay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.MeshRelay;
import com.open.spring.mvc.calls.kit.CallRelayChannel;
import com.open.spring.mvc.person.Person;

/**
 * POST /api/calls/relay over both transports: what reaches the pages, every refusal, and each channel's
 * own rate per person.
 */
class CallRelayHttpTest {

    private static final String ORIGIN = "http://localhost:4500";
    private final ObjectMapper json = Jackson2ObjectMapperBuilder.json().build();

    /** A test channel: notes of up to 64 bytes, one a second, drawn on the TV; eve may not post. */
    private static final class Notes implements CallRelayChannel {
        @Override
        public String name() {
            return "note";
        }

        @Override
        public boolean allows(Person person, CallRoomEntity room) {
            return !"eve".equals(person.getUid());
        }

        @Override
        public int maxBytes() {
            return 64;
        }

        @Override
        public Duration minInterval() {
            return Duration.ofSeconds(1);
        }

        @Override
        public boolean drawnOnTv() {
            return true;
        }
    }

    private CallTestStore store;
    private MockMvc mvc;
    private CallRoomEntity room;

    private void call(CallTestStore withStore) {
        store = withStore.with(new Notes());
        Person ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person niko = store.person(2, "niko", "ROLE_USER", "ROLE_STUDENT");
        Person eve = store.person(3, "eve", "ROLE_USER", "ROLE_STUDENT");
        store.person(5, "stranger", "ROLE_USER", "ROLE_STUDENT");
        store.group(12, "Binary Beasts", ada, niko, eve);
        room = store.service.openFor(ada, CallContextType.GROUP, "12", null);
        CallApiRestController calls = store.controller();
        mvc = MockMvcBuilders.standaloneSetup(calls, store.relayController(calls))
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .build();
    }

    private void inCall(String uid) {
        CallParticipant participant = new CallParticipant(CallTestStore.identityOf(uid), uid, Set.of("ROLE_STUDENT"));
        store.presence.rememberPass(participant);
        store.connections.joined(room.getRoomName(), "c-" + uid, participant.identity());
    }

    private ResultActions relay(String uid, String channel, String payload, String to) throws Exception {
        String body = "{\"callId\":" + room.getId() + ",\"channel\":\"" + channel + "\",\"payload\":" + payload
                + (to == null ? "" : ",\"to\":\"" + to + "\"") + "}";
        return mvc.perform(post("/api/calls/relay").principal(CallTestStore.login(store.people.findByUid(uid)))
                .header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    @Test
    @SuppressWarnings("unchecked")
    void onGaleneSpringSendsThePostAsItselfToTheRoomAndTheScreen() throws Exception {
        call(new CallTestStore());
        when(store.galene.relay(anyString(), any(), any(), anyBoolean())).thenReturn(true);
        inCall("ada");

        relay("ada", "note", "{\"text\":\"look here\"}", null).andExpect(status().isNoContent());

        ArgumentCaptor<Map<String, Object>> message = ArgumentCaptor.forClass(Map.class);
        verify(store.galene).relay(eq(room.getRoomName()), message.capture(), isNull(), eq(true));
        assertEquals("note", message.getValue().get("channel"));
        assertEquals(CallTestStore.identityOf("ada"), message.getValue().get("from"));
        assertEquals("look here", ((JsonNode) message.getValue().get("data")).get("text").asText());
        assertEquals(store.scheduler.clock.instant().toString(), message.getValue().get("sentAt"));
    }

    @Test
    void onTheMeshEveryPageGetsARelayFrameOrOnlyThePersonItIsFor() throws Exception {
        call(CallTestStore.mesh());
        String roomName = room.getRoomName();
        CallParticipant ada = new CallParticipant(CallTestStore.identityOf("ada"), "ada", Set.of("ROLE_STUDENT"));
        CallParticipant niko = new CallParticipant(CallTestStore.identityOf("niko"), "niko", Set.of("ROLE_STUDENT"));
        CallParticipant eve = new CallParticipant(CallTestStore.identityOf("eve"), "eve", Set.of("ROLE_STUDENT"));
        List.of(ada, niko, eve).forEach(store.presence::rememberPass);
        MeshRelay.Joined adaPage = store.mesh.join(roomName, ada.identity(), store.mesh.issuePass(roomName, ada.identity()));
        MeshRelay.Joined nikoPage = store.mesh.join(roomName, niko.identity(), store.mesh.issuePass(roomName, niko.identity()));
        MeshRelay.Joined evePage = store.mesh.join(roomName, eve.identity(), store.mesh.issuePass(roomName, eve.identity()));

        relay("ada", "note", "{\"text\":\"all\"}", null).andExpect(status().isNoContent());
        relay("niko", "note", "{\"text\":\"just ada\"}", ada.identity()).andExpect(status().isNoContent());

        List<JsonNode> toAda = relayFrames(adaPage);
        List<JsonNode> toEve = relayFrames(evePage);
        assertEquals(2, toAda.size(), "the sender gets its own post too");
        assertEquals("note", toAda.get(0).get("channel").asText());
        assertEquals(ada.identity(), toAda.get(0).get("from").asText());
        assertEquals("all", toAda.get(0).get("data").get("text").asText());
        assertTrue(toAda.get(0).has("sentAt"));
        assertEquals(niko.identity(), toAda.get(1).get("from").asText());
        assertEquals(1, toEve.size(), "eve doesn't get what was for ada");
        assertEquals(1, relayFrames(nikoPage).size());
    }

    private List<JsonNode> relayFrames(MeshRelay.Joined page) {
        return store.meshFrames.stream()
                .filter(frame -> frame.getKey().equals(MeshRelay.TOPIC + page.inbox()))
                .map(frame -> json.<JsonNode>valueToTree(frame.getValue()))
                .filter(frame -> frame.get("type").asText().equals("relay"))
                .toList();
    }

    @Test
    void everyRefusalHasItsReason() throws Exception {
        call(new CallTestStore());
        when(store.galene.relay(anyString(), any(), any(), anyBoolean())).thenReturn(true);
        inCall("ada");
        inCall("eve");

        relay("ada", "nope", "{}", null).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("UNKNOWN_CHANNEL"));
        relay("stranger", "note", "{}", null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_MEMBER"));
        relay("niko", "note", "{}", null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_IN_CALL"));
        relay("eve", "note", "{}", null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ALLOWED"));
        relay("ada", "note", "{\"text\":\"" + "x".repeat(80) + "\"}", null).andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.reason").value("TOO_LARGE"));
        relay("ada", "note", "{}", CallTestStore.identityOf("niko")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("PARTICIPANT_NOT_FOUND"));
        mvc.perform(post("/api/calls/relay").principal(CallTestStore.login(store.people.findByUid("ada")))
                        .header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channel\":\"note\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("invalid_body"));
        mvc.perform(post("/api/calls/relay").principal(CallTestStore.login(store.people.findByUid("ada")))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("origin_rejected"));
        verify(store.galene, never()).relay(anyString(), any(), any(), anyBoolean());

        when(store.galene.relay(anyString(), any(), any(), anyBoolean())).thenReturn(false);
        relay("ada", "note", "{}", null).andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(jsonPath("$.reason").value("MEDIA_UNAVAILABLE"));
    }

    @Test
    void eachPersonHasEachChannelsRateToThemselves() throws Exception {
        call(new CallTestStore());
        when(store.galene.relay(anyString(), any(), any(), anyBoolean())).thenReturn(true);
        inCall("ada");
        inCall("niko");

        relay("ada", "note", "{}", null).andExpect(status().isNoContent());
        relay("ada", "note", "{}", null).andExpect(status().isNoContent()); // a small burst is fine
        relay("ada", "note", "{}", null).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(jsonPath("$.reason").value("SLOW_DOWN"));
        relay("niko", "note", "{}", null).andExpect(status().isNoContent());
        relay("ada", "hand", "{\"action\":\"raise\"}", null).andExpect(status().isNoContent());

        store.scheduler.clock.advance(Duration.ofSeconds(1));
        relay("ada", "note", "{}", null).andExpect(status().isNoContent());
        relay("ada", "note", "{}", null).andExpect(status().isTooManyRequests());
    }

    @Test
    void theRelayLimitsFollowTheSettings() {
        call(new CallTestStore());
        store.properties.getRelay().setHandPerSecond(4);

        assertEquals(Duration.ofMillis(250), store.kit.channel("hand").orElseThrow().minInterval());
    }
}
