package com.open.spring.mvc.calls.pointer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.open.spring.mvc.calls.relay.CallRelayRestController;
import com.open.spring.mvc.calls.video.InCallTestCall;
import com.open.spring.mvc.person.Person;

/**
 * The pointer's and the ink's TV copies on the relay (channels pointer and ink): four a second per
 * person, drawn on the room TV, refused while a moderator has muted pointers; Clear from anyone who
 * isn't a moderator is refused; and the mute routes.
 */
class CallPointerRelayTest {

    private InCallTestCall call;
    private CallPointerService pointers;
    private CallPointerSection section;

    private void setUp() {
        call = InCallTestCall.galene();
        pointers = new CallPointerService(call.seats, call.store.directory);
        section = new CallPointerSection(pointers);
        call.store.with(section);
        CallPointerChannels.of(pointers, call.store.properties, call.store.policy).forEach(call.store::with);
        var calls = call.calls();
        call.serve(new CallRelayRestController(calls, call.store.relay), new CallPointerApiRestController(calls, pointers));
        call.joins(call.teacher);
        call.joins(call.ada);
    }

    private ResultActions relay(Person person, String channel, String payload) throws Exception {
        return call.send(post("/api/calls/relay").content("{\"callId\":" + call.id() + ",\"channel\":\"" + channel
                + "\",\"payload\":" + payload + "}"), person);
    }

    @Test
    void aPointersTvCopyIsFourASecondAndDrawnOnTheTv() throws Exception {
        setUp();
        relay(call.ada, "pointer", "{\"x\":0.5,\"y\":0.25,\"on\":\"" + InCallTestCall.identity(call.teacher) + "\"}")
                .andExpect(status().isNoContent());
        relay(call.ada, "pointer", "{\"x\":0.5,\"y\":0.3}").andExpect(status().isNoContent());
        relay(call.ada, "pointer", "{\"x\":0.5,\"y\":0.35}").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.reason").value("SLOW_DOWN"));
        call.store.scheduler.advance(Duration.ofMillis(250));
        relay(call.ada, "pointer", "{\"x\":0.5,\"y\":0.4}").andExpect(status().isNoContent());
        verify(call.store.galene, atLeastOnce()).relay(eq(call.roomName()), any(), isNull(), eq(true));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theTvCopyCarriesTheSendersRoleWhateverThePageSays() throws Exception {
        setUp();
        relay(call.ada, "pointer", "{\"x\":0.5,\"y\":0.25,\"role\":\"teacher\"}").andExpect(status().isNoContent());
        org.mockito.ArgumentCaptor<java.util.Map<String, Object>> message = org.mockito.ArgumentCaptor.forClass(java.util.Map.class);
        verify(call.store.galene, atLeastOnce()).relay(eq(call.roomName()), message.capture(), isNull(), eq(true));
        assertEquals("student", ((com.fasterxml.jackson.databind.JsonNode) message.getValue().get("data")).get("role").asText());
    }

    @Test
    void aTvCopyLargerThanItsCapIsRefused() throws Exception {
        setUp();
        relay(call.ada, "ink", "{\"s\":\"a1\",\"p\":\"" + "x".repeat(600) + "\"}").andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.reason").value("TOO_LARGE"));
    }

    @Test
    void onlyAModeratorClearsTheInk() throws Exception {
        setUp();
        relay(call.ada, "ink", "{\"clear\":true}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ALLOWED"));
        relay(call.teacher, "ink", "{\"clear\":true}").andExpect(status().isNoContent());
        relay(call.ada, "ink", "{\"undo\":\"a1\"}").andExpect(status().isNoContent());
    }

    @Test
    void whilePointersAreMutedOnlyModeratorsPoint() throws Exception {
        setUp();
        call.send(post("/api/calls/" + call.id() + "/pointer/mute"), call.ada).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        call.send(post("/api/calls/" + call.id() + "/pointer/mute"), call.teacher).andExpect(status().isOk())
                .andExpect(jsonPath("$.muted").value(true));
        assertEquals(Map.of("muted", true), section.stateFor(call.room).orElseThrow());

        relay(call.ada, "pointer", "{\"x\":0.1,\"y\":0.1}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ALLOWED"));
        relay(call.ada, "ink", "{\"s\":\"a1\",\"p\":[[1,2]]}").andExpect(status().isForbidden());
        relay(call.teacher, "pointer", "{\"x\":0.1,\"y\":0.1}").andExpect(status().isNoContent());

        call.send(post("/api/calls/" + call.id() + "/pointer/unmute"), call.teacher).andExpect(status().isOk())
                .andExpect(jsonPath("$.muted").value(false));
        assertTrue(section.stateFor(call.room).isEmpty());
        relay(call.ada, "pointer", "{\"x\":0.1,\"y\":0.1}").andExpect(status().isNoContent());
    }
}
