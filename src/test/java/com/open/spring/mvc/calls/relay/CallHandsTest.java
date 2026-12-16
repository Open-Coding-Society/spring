package com.open.spring.mvc.calls.relay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.person.Person;

/**
 * Raised hands through the hand relay channel: kept in the order they went up and shown through the room
 * envelope, never delivered as messages; a moderator lowers anyone's or all.
 */
class CallHandsTest {

    private static final String ORIGIN = "http://localhost:4500";

    private CallTestStore store;
    private MockMvc mvc;
    private CallRoomEntity room;

    @BeforeEach
    void setUp() {
        store = new CallTestStore();
        Person ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person niko = store.person(2, "niko", "ROLE_USER", "ROLE_STUDENT");
        store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        store.group(12, "Binary Beasts", ada, niko);
        room = store.service.openFor(ada, CallContextType.GROUP, "12", null);
        for (String[] who : List.of(new String[] { "ada", "ROLE_STUDENT" }, new String[] { "niko", "ROLE_STUDENT" },
                new String[] { "mort", "ROLE_TEACHER" })) {
            CallParticipant participant = new CallParticipant(CallTestStore.identityOf(who[0]), who[0], Set.of(who[1]));
            store.presence.rememberPass(participant);
            store.connections.joined(room.getRoomName(), "c-" + who[0], participant.identity());
        }
        CallApiRestController calls = store.controller();
        mvc = MockMvcBuilders.standaloneSetup(calls, store.relayController(calls))
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
    }

    private ResultActions hand(String uid, String payload) throws Exception {
        store.scheduler.clock.advance(Duration.ofSeconds(1)); // keeps each step inside the hand rate
        return mvc.perform(post("/api/calls/relay").principal(CallTestStore.login(store.people.findByUid(uid)))
                .header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON)
                .content("{\"callId\":" + room.getId() + ",\"channel\":\"hand\",\"payload\":" + payload + "}"));
    }

    @SuppressWarnings("unchecked")
    private List<String> hands() {
        ArgumentCaptor<Map<String, Object>> sent = ArgumentCaptor.forClass(Map.class);
        verify(store.galene, atLeastOnce()).publish(eq(room.getRoomName()), sent.capture());
        return (List<String>) sent.getValue().get("hands");
    }

    @Test
    void handsAreListedInTheOrderTheyWentUpAndNothingIsSentAsAMessage() throws Exception {
        hand("niko", "{\"action\":\"raise\"}").andExpect(status().isNoContent());
        hand("ada", "{\"action\":\"raise\"}").andExpect(status().isNoContent());
        hand("niko", "{\"action\":\"raise\"}").andExpect(status().isNoContent()); // already up: stays first

        assertEquals(List.of(CallTestStore.identityOf("niko"), CallTestStore.identityOf("ada")), hands());
        verify(store.galene, never()).relay(anyString(), any(), any(), anyBoolean());
    }

    @Test
    void aPersonLowersTheirOwnHandAndOnlyAModeratorLowersAnothers() throws Exception {
        hand("ada", "{\"action\":\"raise\"}").andExpect(status().isNoContent());
        hand("niko", "{\"action\":\"raise\"}").andExpect(status().isNoContent());

        hand("niko", "{\"action\":\"lower\",\"identity\":\"" + CallTestStore.identityOf("ada") + "\"}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_ALLOWED"));
        hand("niko", "{\"action\":\"lower\"}").andExpect(status().isNoContent());
        assertEquals(List.of(CallTestStore.identityOf("ada")), hands());

        hand("mort", "{\"action\":\"lower\",\"identity\":\"" + CallTestStore.identityOf("ada") + "\"}")
                .andExpect(status().isNoContent());
        assertEquals(List.of(), hands());
    }

    @Test
    void onlyAModeratorLowersEveryHand() throws Exception {
        hand("ada", "{\"action\":\"raise\"}").andExpect(status().isNoContent());
        hand("niko", "{\"action\":\"raise\"}").andExpect(status().isNoContent());

        hand("ada", "{\"action\":\"lower-all\"}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ALLOWED"));
        hand("mort", "{\"action\":\"lower-all\"}").andExpect(status().isNoContent());

        assertEquals(List.of(), hands());
    }

    @Test
    void anUnknownActionIsRefusedAndLeavingLowersTheHand() throws Exception {
        hand("ada", "{\"action\":\"wave\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("invalid_body"));
        hand("ada", "{\"action\":\"raise\"}").andExpect(status().isNoContent());

        store.connections.left(room.getRoomName(), "c-ada", CallTestStore.identityOf("ada"));

        assertEquals(List.of(), hands());
    }
}
