package com.open.spring.mvc.calls.pairing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallConnectionService;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallScreenGroup;
import com.open.spring.mvc.calls.CallState;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.person.Person;

/**
 * Unpairing a TV ends it at once: it is sent out of the call and the screen subgroup, its old pass
 * gets it nowhere if it turns up again, and its key no longer reads the feed.
 */
class CallDisplayUnpairTest {

    private static final String ORIGIN = "http://localhost:4500";
    private static final ObjectMapper JSON = new ObjectMapper();

    private CallTestStore store;
    private PairingTestStore pairing;
    private MockMvc mvc;
    private Person teacher;
    private String key;
    private CallRoomEntity room;

    private void pairATv(CallTestStore calls) throws Exception {
        store = calls;
        pairing = new PairingTestStore(store);
        mvc = pairing.mvc();
        teacher = store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        store.group(12, "Binary Beasts", teacher);
        JsonNode tv = JSON.readTree(mvc.perform(page(post("/api/calls/displays/codes"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        key = tv.get("deviceKey").asText();
        mvc.perform(page(post("/api/calls/displays/claim")).principal(CallTestStore.login(teacher))
                .content("{\"code\":\"" + tv.get("code").asText() + "\",\"contextType\":\"GROUP\",\"contextKey\":\"12\"}"))
                .andExpect(status().isOk());
        room = store.rooms.findByContextTypeAndContextKey(CallContextType.GROUP, "12").orElseThrow();
        room.setState(CallState.LIVE);
    }

    private static MockHttpServletRequestBuilder page(MockHttpServletRequestBuilder request) {
        return request.header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON);
    }

    private ResultActions withKey(String path, String body) throws Exception {
        return mvc.perform(page(post("/api/calls/displays/" + path)).header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                .content(body));
    }

    private void unpair() throws Exception {
        mvc.perform(page(delete("/api/calls/displays/" + pairing.rows().get(0).getId())).principal(CallTestStore.login(teacher)))
                .andExpect(status().isNoContent());
    }

    @Test
    void anUnpairedTvIsSentOutAndItsOldPassGetsItNowhere() throws Exception {
        pairATv(new CallTestStore());
        withKey("pass?join=1", "{}").andExpect(status().isOk());
        String identity = pairing.claims.identityOf(pairing.rows().get(0));
        String screen = CallScreenGroup.of(room.getRoomName());
        store.connections.joined(screen, "s-tv", identity);
        assertEquals(Map.of("s-tv", identity), store.presence.screenConnections(room.getRoomName()));
        verify(store.galene, never()).kickConnection(screen, "s-tv", CallConnectionService.UNPAIRED);

        unpair();

        verify(store.galene).kick(screen, identity, CallConnectionService.UNPAIRED);
        verify(store.galene).kick(room.getRoomName(), identity, CallConnectionService.UNPAIRED);
        // Its pass is good for a minute more: arriving with it again, in either group, sends it straight out.
        store.connections.joined(screen, "s-tv-again", identity);
        store.connections.joined(room.getRoomName(), "c-tv-again", identity);
        verify(store.galene).kickConnection(screen, "s-tv-again", CallConnectionService.UNPAIRED);
        verify(store.galene).kickConnection(room.getRoomName(), "c-tv-again", CallConnectionService.UNPAIRED);
        assertFalse(store.presence.screenConnections(room.getRoomName()).containsKey("s-tv-again"));
    }

    @Test
    void anUnpairedTvsKeyNoLongerReadsTheFeed() throws Exception {
        pairATv(new CallTestStore());
        withKey("feed", "{\"status\":\"idle\"}").andExpect(status().isOk());

        unpair();
        store.scheduler.advance(Duration.ofSeconds(5));

        withKey("feed", "{\"status\":\"idle\"}").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.reason").value("UNPAIRED"));
        assertEquals(Optional.empty(), pairing.keyRoute.principalFor(key));
    }

    @Test
    void aPassForAnotherRoomIsNoPassForThisOne() throws Exception {
        pairATv(new CallTestStore());
        withKey("pass?join=1", "{}").andExpect(status().isOk());
        String identity = pairing.claims.identityOf(pairing.rows().get(0));

        assertTrue(pairing.claims.admits(identity, room.getRoomName()));
        assertFalse(pairing.claims.admits(identity, "some-other-room"));
        assertTrue(pairing.claims.admits("someone-else", "some-other-room"), "a guard admits whom it doesn't know");
    }

    @Test
    void onAMeshCallUnpairingEndsTheFeedToo() throws Exception {
        pairATv(CallTestStore.mesh());
        withKey("feed", "{\"status\":\"idle\"}").andExpect(status().isOk());

        unpair();
        store.scheduler.advance(Duration.ofSeconds(5));

        withKey("feed", "{\"status\":\"idle\"}").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.reason").value("UNPAIRED"));
        withKey("pass", "{}").andExpect(status().isUnauthorized());
    }

    @Test
    void aPairingThatRanOutEndsLikeAnUnpairing() throws Exception {
        pairATv(new CallTestStore());
        withKey("pass?join=1", "{}").andExpect(status().isOk());
        String identity = pairing.claims.identityOf(pairing.rows().get(0));

        store.scheduler.advance(Duration.ofHours(12));

        assertFalse(pairing.claims.admits(identity, room.getRoomName()));
        withKey("feed", "{\"status\":\"idle\"}").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.reason").value("UNPAIRED"));
    }
}
