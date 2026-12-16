package com.open.spring.mvc.calls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.person.Person;

/**
 * A person's second connection that only sends their screen. On the mesh it is a peer set of its own
 * (POST .../mesh/join with shareOnly), takes a place toward calls.mesh.max-people and leaves with its
 * person; on Galène it is the presenter connection into the room's screen subgroup, after Allow
 * (CallDisplaySubgroupTest). Either way the envelope marks the person shareOnly.
 */
class CallShareOnlyConnectionTest {

    private static final String ORIGIN = "http://localhost:4500";
    private final ObjectMapper json = Jackson2ObjectMapperBuilder.json().build();

    private CallTestStore store;
    private MockMvc mvc;
    private long id;

    private void meshCall() throws Exception {
        store = CallTestStore.mesh();
        Person ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person niko = store.person(2, "niko", "ROLE_USER", "ROLE_STUDENT");
        store.person(3, "eve", "ROLE_USER", "ROLE_STUDENT");
        store.group(12, "Binary Beasts", ada, niko, store.people.findByUid("eve"));
        CallApiRestController calls = store.controller();
        mvc = MockMvcBuilders.standaloneSetup(calls, store.meshController(calls))
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .build();
        id = store.service.openFor(ada, CallContextType.GROUP, "12", null).getId();
    }

    private UsernamePasswordAuthenticationToken as(String uid) {
        return CallTestStore.login(store.people.findByUid(uid));
    }

    private ResultActions post(String path, String uid, String body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/calls/" + id + path).principal(as(uid))
                .header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private String pass(String uid) throws Exception {
        String response = post("/token", uid, "").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("token").asText();
    }

    private ResultActions join(String uid, boolean shareOnly) throws Exception {
        return post("/mesh/join", uid, "{\"token\":\"" + pass(uid) + "\",\"shareOnly\":" + shareOnly + "}");
    }

    private JsonNode joined(String uid, boolean shareOnly) throws Exception {
        String response = join(uid, shareOnly).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        store.scheduler.runDue();
        return json.readTree(response);
    }

    private List<JsonNode> framesTo(JsonNode page) {
        return store.meshFrames.stream()
                .filter(frame -> frame.getKey().equals(MeshRelay.TOPIC + page.get("inbox").asText()))
                .map(frame -> json.<JsonNode>valueToTree(frame.getValue()))
                .toList();
    }

    @Test
    void aShareOnlyConnectionJoinsAsItsPersonAndTheOthersSeeItIsOnlyAScreen() throws Exception {
        meshCall();
        JsonNode niko = joined("niko", false);
        JsonNode ada = joined("ada", false);

        JsonNode share = joined("ada", true);

        assertEquals(CallTestStore.identityOf("ada"), share.get("identity").asText());
        List<JsonNode> toNiko = framesTo(niko);
        JsonNode arrived = toNiko.stream().filter(f -> f.get("type").asText().equals("peer-joined")).reduce((a, b) -> b).get();
        assertEquals(share.get("connection").asText(), arrived.get("connection").asText());
        assertTrue(arrived.get("shareOnly").asBoolean());
        JsonNode room = toNiko.stream().filter(f -> f.get("type").asText().equals("room")).reduce((a, b) -> b).get();
        assertTrue(room.get("room").get("people").get(CallTestStore.identityOf("ada")).get("shareOnly").asBoolean());
        assertEquals(2, store.presence.present(store.room(id).getRoomName()).size(), "still two people");
        assertTrue(ada.get("peers").size() >= 1);
    }

    @Test
    void onlySomeoneInTheCallMayShareAndOnlyOnce() throws Exception {
        meshCall();
        joined("niko", false);

        join("ada", true).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_IN_CALL"));
        joined("ada", false);
        joined("ada", true);
        join("ada", true).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("ALREADY_SHARING"));
    }

    @Test
    void aShareTakesAPlaceOfItsOwn() throws Exception {
        meshCall();
        store.properties.getMesh().setMaxPeople(2);
        joined("niko", false);
        joined("ada", false);

        join("ada", true).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("ROOM_FULL"));
    }

    @Test
    void theShareLeavesWithItsPerson() throws Exception {
        meshCall();
        joined("niko", false);
        JsonNode ada = joined("ada", false);
        JsonNode share = joined("ada", true);

        post("/mesh/leave", "ada", "{\"connection\":\"" + ada.get("connection").asText() + "\"}")
                .andExpect(status().isNoContent());
        store.scheduler.runDue();

        JsonNode last = framesTo(share).get(framesTo(share).size() - 1);
        assertEquals("kicked", last.get("type").asText());
        assertEquals("LEFT", last.get("reason").asText());
        assertEquals(Set.of(CallTestStore.identityOf("niko")),
                Set.copyOf(store.presence.present(store.room(id).getRoomName()).stream().map(CallParticipant::identity).toList()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void onGaleneThePresentersScreenConnectionMarksThemShareOnly() {
        store = new CallTestStore();
        Person ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        store.group(12, "Binary Beasts", ada);
        String room = store.service.openFor(ada, CallContextType.GROUP, "12", null).getRoomName();
        CallParticipant adaIn = new CallParticipant(CallTestStore.identityOf("ada"), "ada", Set.of("ROLE_STUDENT"));
        store.presence.rememberPass(adaIn);
        store.connections.joined(room, "c-ada", adaIn.identity());
        store.presence.show(room, adaIn.identity(), true, 4);

        store.connections.joined(CallScreenGroup.of(room), "s-ada", adaIn.identity());

        ArgumentCaptor<Map<String, Object>> sent = ArgumentCaptor.forClass(Map.class);
        verify(store.galene, atLeastOnce()).publish(eq(room), sent.capture());
        Map<String, Object> people = (Map<String, Object>) sent.getValue().get("people");
        assertEquals(true, ((Map<String, Object>) people.get(adaIn.identity())).get("shareOnly"));
    }
}
