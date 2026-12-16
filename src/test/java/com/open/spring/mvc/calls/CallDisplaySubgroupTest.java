package com.open.spring.mvc.calls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.kit.CallPassGuard;
import com.open.spring.mvc.person.Person;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * The room's screen subgroup on Galène (<group>/<room>/screen): a room display's watch pass is for it
 * alone, so a TV never receives a camera or a microphone; a presenter gets a pass into it only after
 * tapping Allow, and is sent out of it when their screen comes off; anyone else who turns up there is
 * sent out by Spring, its operator.
 */
class CallDisplaySubgroupTest {

    private static final String ORIGIN = "http://localhost:4500";

    private CallTestStore store;
    private MockMvc mvc;
    private UsernamePasswordAuthenticationToken ada;
    private UsernamePasswordAuthenticationToken teacher;
    private CallRoomEntity room;
    private String roomName;
    private String screen;
    private String adaId;

    @BeforeEach
    void setUp() {
        store = new CallTestStore();
        Person adaPerson = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        ada = CallTestStore.login(adaPerson);
        teacher = CallTestStore.login(store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER"));
        store.group(12, "Binary Beasts", adaPerson);
        room = store.service.openFor(adaPerson, CallContextType.GROUP, "12", null);
        roomName = room.getRoomName();
        screen = CallScreenGroup.of(roomName);
        adaId = CallTestStore.identityOf("ada");
        CallParticipant adaInCall = new CallParticipant(adaId, "ada", Set.of("ROLE_STUDENT"));
        store.presence.rememberPass(adaInCall);
        store.presence.joined(roomName, "c-ada", adaInCall);
        mvc = MockMvcBuilders.standaloneSetup(store.controller())
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
    }

    private ResultActions act(UsernamePasswordAuthenticationToken who, String path) throws Exception {
        return mvc.perform(post("/api/calls/" + room.getId() + path).principal(who)
                .header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON));
    }

    private static Claims claimsOf(String token) {
        return Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(Base64.getUrlDecoder().decode(CallTestStore.GALENE_KEY)))
                .build().parseSignedClaims(token).getPayload();
    }

    private String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    @Test
    void aRoomDisplaysPassMayOnlyWatchTheScreenSubgroup() throws Exception {
        String response = body(act(teacher, "/display").andExpect(status().isOk()));

        var answer = new ObjectMapper().readTree(response);
        assertEquals("ocs/" + roomName + "/screen", answer.get("group").asText());
        assertEquals(false, answer.get("canModerate").asBoolean());
        Claims claims = claimsOf(answer.get("token").asText());
        String display = CallIdentity.ofDisplay("mort", CallTestStore.GALENE_KEY);
        assertEquals(display, claims.getSubject(), "a name of its own, never the teacher's");
        assertEquals(Set.of(CallTestStore.GALENE_URL + "/group/ocs/" + roomName + "/screen/"), claims.getAudience());
        assertEquals(List.of(), claims.get("permissions"));
        verify(store.galene).ready(screen);
        assertTrue(store.presence.isDisplay(display));
    }

    @Test
    void aPresenterGetsAPassIntoTheSubgroupOnlyAfterTappingAllow() throws Exception {
        act(ada, "/display/allow").andExpect(status().isNotFound());
        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());

        String response = body(act(ada, "/display/allow").andExpect(status().isOk()));

        Claims claims = claimsOf(new ObjectMapper().readTree(response).get("pass").get("token").asText());
        assertEquals(adaId, claims.getSubject());
        assertEquals(Set.of(CallTestStore.GALENE_URL + "/group/ocs/" + roomName + "/screen/"), claims.getAudience());
        assertEquals(List.of("present"), claims.get("permissions"));
    }

    @Test
    void theSubgroupAdmitsAPresenterOnlyWhileTheirScreenIsAllowed() throws Exception {
        store.connections.joined(screen, "s-early", adaId);
        verify(store.galene).kickConnection(screen, "s-early", CallConnectionService.NOT_ON_DISPLAY);

        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());
        act(ada, "/display/allow").andExpect(status().isOk());
        store.connections.joined(screen, "s-ada", adaId);

        assertEquals(Map.of("s-ada", adaId), store.presence.screenConnections(roomName));
        verify(store.galene, never()).kickConnection(screen, "s-ada", CallConnectionService.NOT_ON_DISPLAY);
    }

    @Test
    void hidingSendsThePresenterOutOfTheSubgroup() throws Exception {
        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());
        act(ada, "/display/allow").andExpect(status().isOk());

        act(teacher, "/participants/" + adaId + "/hide").andExpect(status().isNoContent());

        verify(store.galene).kick(screen, adaId, "HIDDEN");
    }

    @Test
    void aDisplayAGuardNoLongerAdmitsIsSentOutWhereverItTurnsUp() {
        String display = CallIdentity.ofDisplay("mort", CallTestStore.GALENE_KEY);
        store.presence.rememberDisplay(display);
        store.with((CallPassGuard) (identity, roomName) -> !identity.equals(display));

        store.connections.joined(screen, "s-tv", display);
        store.connections.joined(roomName, "c-tv", display);

        verify(store.galene).kickConnection(screen, "s-tv", CallConnectionService.UNPAIRED);
        verify(store.galene).kickConnection(roomName, "c-tv", CallConnectionService.UNPAIRED);
    }

    @Test
    void catchingUpWithTheSubgroupKeepsDisplaysAndSendsOutStrangers() {
        String display = CallIdentity.ofDisplay("mort", CallTestStore.GALENE_KEY);
        store.presence.rememberDisplay(display);

        store.connections.synced(screen, Map.of("s-tv", display, "s-who", "someone-else"));

        assertEquals(Map.of("s-tv", display), store.presence.screenConnections(roomName));
        verify(store.galene).kickConnection(screen, "s-who", CallConnectionService.NOT_ON_DISPLAY);
        verify(store.galene, never()).kickConnection(screen, "s-tv", CallConnectionService.UNPAIRED);
    }
}
