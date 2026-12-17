package com.open.spring.mvc.calls.wall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.video.InCallTestCall;
import com.open.spring.mvc.person.Person;

/**
 * The supervision wall: a teacher's watch passes on each live call's own group (at most
 * calls.wall.max-rooms), Listen to one at a time, Leave; each room's envelope names who watches from the
 * wall; and a wall watcher never counts as a supervisor unless calls.wall.counts-as-supervision says so.
 */
class CallWallHttpTest {

    private final ObjectMapper json = new ObjectMapper();
    private InCallTestCall call;
    private CallWallSettings settings;
    private CallWallService wall;
    private CallWallSection section;

    private void setUp(InCallTestCall testCall) {
        call = testCall;
        settings = new CallWallSettings();
        wall = new CallWallService(call.store.service, call.store.presence, call.store.directory,
                call.store.properties, settings);
        section = new CallWallSection(wall);
        call.store.with(section);
        call.store.with(new CallWallSupervision(wall, settings));
        call.serve(new CallWallApiRestController(call.calls(), wall));
    }

    private ResultActions passes(Person person, long... ids) throws Exception {
        StringBuilder list = new StringBuilder();
        for (long id : ids) {
            list.append(list.isEmpty() ? "" : ",").append(id);
        }
        return call.send(post("/api/calls/wall/passes").content("{\"callIds\":[" + list + "]}"), person);
    }

    private JsonNode claims(String token) throws Exception {
        return json.readTree(new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8));
    }

    @Test
    void aTeacherGetsAWatchPassOnEachLiveCallsOwnGroup() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.ada);
        String answer = passes(call.teacher, call.id()).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].callId").value(call.id()))
                .andExpect(jsonPath("$[0].live").value(true))
                .andExpect(jsonPath("$[0].count").value(1))
                .andExpect(jsonPath("$[0].pass.group").value(call.store.properties.getGalene().groupOf(call.roomName())))
                .andExpect(jsonPath("$[0].pass.canModerate").value(false))
                .andReturn().getResponse().getContentAsString();
        JsonNode claims = claims(json.readTree(answer).get(0).get("pass").get("token").asText());
        assertEquals(List.of(), json.convertValue(claims.get("permissions"), List.class), "a watch pass: it sends nothing");
        String identity = claims.get("sub").asText();
        assertEquals("wall", call.store.presence.watcherOf(identity).kind());
        assertFalse(identity.equals(InCallTestCall.identity(call.teacher)), "the wall has an identity of its own");
    }

    @Test
    void onlyStaffAndOnlyUpToTheCap() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.ada);
        passes(call.ada, call.id()).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_STAFF"));
        settings.setMaxRooms(1);
        passes(call.teacher, call.id(), call.id() + 1).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("WALL_FULL"));
        call.send(post("/api/calls/wall/passes").content("{}"), call.teacher).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("invalid_body"));
    }

    @Test
    void aRoomThatIsNotLiveGetsNoPass() throws Exception {
        setUp(InCallTestCall.galene());
        CallRoomEntity quiet = call.store.service.openFor(call.teacher, CallContextType.COURSE, "CSA", null);
        passes(call.teacher, quiet.getId()).andExpect(status().isOk()).andExpect(jsonPath("$[0].live").value(false))
                .andExpect(jsonPath("$[0].pass").doesNotExist());
    }

    @Test
    void theRoomSaysWhoWatchesFromTheWallAndWhoListens() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.ada);
        String answer = passes(call.teacher, call.id()).andReturn().getResponse().getContentAsString();
        String identity = claims(json.readTree(answer).get(0).get("pass").get("token").asText()).get("sub").asText();
        assertTrue(section.stateFor(call.room).isEmpty(), "not until the wall connects");

        call.store.connections.joined(call.roomName(), "wall-1", identity);
        assertEquals(Map.of("watching", List.of("teacher"), "listening", List.of()), section.stateFor(call.room).orElseThrow());
        call.send(post("/api/calls/wall/listen").content("{\"callId\":" + call.id() + "}"), call.teacher)
                .andExpect(status().isOk()).andExpect(jsonPath("$.listening").value(call.id()));
        assertEquals(Map.of("watching", List.of("teacher"), "listening", List.of("teacher")), section.stateFor(call.room).orElseThrow());

        call.send(delete("/api/calls/wall"), call.teacher).andExpect(status().isNoContent());
        assertNull(call.store.presence.watcherOf(identity), "Leave forgets the wall's identity");
    }

    @Test
    void aWallWatcherIsNeverASupervisorUnlessTheSchoolSaysSo() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.ada);
        String answer = passes(call.teacher, call.id()).andReturn().getResponse().getContentAsString();
        String identity = claims(json.readTree(answer).get(0).get("pass").get("token").asText()).get("sub").asText();
        call.store.connections.joined(call.roomName(), "wall-1", identity);

        assertFalse(call.store.rules.hasSupervisor(call.roomName()), "by default the wall lets no mentor in");
        settings.setCountsAsSupervision(true);
        assertTrue(call.store.rules.hasSupervisor(call.roomName()));
    }

    @Test
    void theMeshHasNoWallPasses() throws Exception {
        setUp(InCallTestCall.mesh());
        passes(call.teacher, call.id()).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("WALL_NEEDS_GALENE"));
    }
}
