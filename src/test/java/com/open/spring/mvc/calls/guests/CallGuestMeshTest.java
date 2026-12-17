package com.open.spring.mvc.calls.guests;

import static com.open.spring.mvc.calls.guests.GuestsTestStore.fromPage;
import static com.open.spring.mvc.calls.guests.GuestsTestStore.guestKey;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.lifecycle.CallLeft;
import com.open.spring.mvc.calls.security.CallKeyRoute;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

/**
 * A guest speaker in a mesh call: the guest key from POST /api/calls/guests/join opens only the six guest
 * mesh routes, which act for the guest's own identity in the invite's room. The key rides the Authorization
 * header, never a URL; a wrong one is refused by the key route; beat, signal and state have a limit per key
 * (they skip the site's limit); and the guest waits again (409) once no teacher is connected.
 */
class CallGuestMeshTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private GuestsTestStore guests;
    private MockMvc mvc;
    private CallRoomEntity room;
    private String roomName;
    private UsernamePasswordAuthenticationToken teacher;

    private void build(CallTestStore calls) throws Exception {
        guests = new GuestsTestStore(calls);
        Person ada = guests.calls.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person mort = guests.calls.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        teacher = CallTestStore.login(mort);
        guests.calls.group(12, "CSA", ada);
        room = guests.calls.service.openFor(mort, CallContextType.COURSE, "CSA", null);
        roomName = room.getRoomName();
        mvc = guests.mvc();
    }

    private String invite() throws Exception {
        String answer = mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/invites")).principal(teacher)
                        .content("{\"guestName\":\"Dr. Rao\",\"organization\":\"UCSD\",\"minutes\":30,\"releasesOnFile\":true}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JSON.readTree(answer).get("token").asText();
    }

    private JsonNode join(String token) throws Exception {
        String answer = mvc.perform(fromPage(post("/api/calls/guests/join")).content("{\"token\":\"" + token + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JSON.readTree(answer);
    }

    private ResultActions mesh(String principal, String step, String body) throws Exception {
        return mvc.perform(fromPage(post("/api/calls/guests/mesh/" + step)).principal(guestKey(principal)).content(body));
    }

    @Test
    void theGuestKeyBecomesTheInvitesPrincipalAndNothingElseDoes() throws Exception {
        build(CallTestStore.mesh());
        guests.teacherIn(roomName, "mort");
        JsonNode pass = join(invite());
        String key = pass.get("key").asText();
        CallGuestMeshKeyRoute route = guests.meshKeys;
        assertEquals(CallRoles.GUEST, route.role());
        assertEquals(CallKeyRoute.BEARER, route.header());
        assertTrue(route.paths().contains("/api/calls/guests/mesh/beat"));
        assertEquals(6, route.paths().size());
        assertEquals(Optional.of("guest:" + guests.invites().get(0).getId()), route.principalFor(key));
        assertEquals(Optional.empty(), route.principalFor(key + "x"));
        assertEquals(Optional.empty(), route.principalFor(""));
        guests.settings.setSpeakersEnabled(false);
        assertEquals(Optional.of("GUESTS_OFF"), route.disabledReason());
    }

    @Test
    void aGuestJoinsTheMeshAsTheirOwnIdentityInTheInvitesRoom() throws Exception {
        build(CallTestStore.mesh());
        guests.teacherIn(roomName, "mort");
        JsonNode pass = join(invite());
        String principal = "guest:" + guests.invites().get(0).getId();
        String joined = mesh(principal, "join", "{\"token\":\"" + pass.get("token").asText() + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.identity").value(pass.get("identity").asText()))
                .andReturn().getResponse().getContentAsString();
        String connection = JSON.readTree(joined).get("connection").asText();
        assertTrue(guests.calls.presence.isPresent(roomName, pass.get("identity").asText()));
        mesh(principal, "hello", "{\"connection\":\"" + connection + "\"}").andExpect(status().isNoContent());
        mesh(principal, "beat", "{\"connection\":\"" + connection + "\"}").andExpect(status().isNoContent());
        mesh(principal, "state", "{\"connection\":\"" + connection + "\",\"muted\":false,\"camera\":\"on\",\"screen\":\"off\"}")
                .andExpect(status().isNoContent());
        mesh(principal, "leave", "{\"connection\":\"" + connection + "\"}").andExpect(status().isNoContent());
        guests.calls.scheduler.runDue(); // the relay reports a leave after the fact, as Galène does
        assertFalse(guests.calls.presence.isPresent(roomName, pass.get("identity").asText()));
    }

    @Test
    void theGuestWaitsAgainOnceTheLastTeacherIsGone() throws Exception {
        build(CallTestStore.mesh());
        CallParticipant mort = guests.teacherIn(roomName, "mort");
        JsonNode pass = join(invite());
        guests.calls.presence.left(roomName, "c-mort");
        guests.speakers.someoneLeft(new CallLeft(room, mort, 0));
        mesh("guest:" + guests.invites().get(0).getId(), "join", "{\"token\":\"" + pass.get("token").asText() + "\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("WAITING_FOR_SUPERVISOR"));
    }

    @Test
    void beatsSignalsAndStatesHaveALimitPerKey() throws Exception {
        build(CallTestStore.mesh());
        guests.teacherIn(roomName, "mort");
        JsonNode pass = join(invite());
        String principal = "guest:" + guests.invites().get(0).getId();
        String joined = mesh(principal, "join", "{\"token\":\"" + pass.get("token").asText() + "\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String connection = JSON.readTree(joined).get("connection").asText();
        for (int i = 0; i < CallGuestLimits.BEAT_BURST; i++) {
            mesh(principal, "beat", "{\"connection\":\"" + connection + "\"}").andExpect(status().isNoContent());
        }
        mesh(principal, "beat", "{\"connection\":\"" + connection + "\"}")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.reason").value("SLOW_DOWN"))
                .andExpect(header().exists("Retry-After"));
        // state has a bucket of its own
        mesh(principal, "state", "{\"connection\":\"" + connection + "\",\"muted\":true}").andExpect(status().isNoContent());
    }

    @Test
    void aPrincipalThatIsNoGuestsIsRefused() throws Exception {
        build(CallTestStore.mesh());
        mesh("guest:999", "beat", "{\"connection\":\"c\"}")
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.reason").value("INVITE_EXPIRED"));
        mvc.perform(fromPage(post("/api/calls/guests/mesh/beat")).principal(CallTestStore.login(guests.calls.person(9, "eve", "ROLE_USER")))
                        .content("{\"connection\":\"c\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void underGaleneTheGuestMeshRoutesAreNotThere() throws Exception {
        build(new CallTestStore());
        guests.teacherIn(roomName, "mort");
        join(invite());
        mesh("guest:" + guests.invites().get(0).getId(), "beat", "{\"connection\":\"c\"}")
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.reason").value("MEDIA_UNAVAILABLE"));
    }
}
