package com.open.spring.mvc.calls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.open.spring.mvc.person.Person;

/**
 * The room display's screens: a moderator asks to show a student's shared screen (show, show-only), the
 * student is asked every time and their screen shows only after they tap Allow, up to
 * calls.display.max-shown; Hide, the student's own "Take my screen off", their leaving and the call ending
 * take it off and clear the Allow. The passes into the screen subgroup are CallDisplaySubgroupTest's.
 */
class CallDisplayHttpTest {

    private static final String ORIGIN = "http://localhost:4500";

    private CallTestStore store;
    private MockMvc mvc;
    private UsernamePasswordAuthenticationToken ada;
    private UsernamePasswordAuthenticationToken grace;
    private UsernamePasswordAuthenticationToken teacher;
    private CallRoomEntity room;
    private String roomName;
    private String adaId;
    private String graceId;

    @BeforeEach
    void setUp() {
        store = new CallTestStore();
        Person adaPerson = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person gracePerson = store.person(2, "grace", "ROLE_USER", "ROLE_STUDENT");
        ada = CallTestStore.login(adaPerson);
        grace = CallTestStore.login(gracePerson);
        teacher = CallTestStore.login(store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER"));
        store.group(12, "Binary Beasts", adaPerson, gracePerson);
        room = store.service.openFor(adaPerson, CallContextType.GROUP, "12", null);
        roomName = room.getRoomName();
        adaId = CallTestStore.identityOf("ada");
        graceId = CallTestStore.identityOf("grace");
        mvc = MockMvcBuilders.standaloneSetup(store.controller())
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
    }

    private ResultActions act(UsernamePasswordAuthenticationToken who, String path) throws Exception {
        return mvc.perform(post("/api/calls/" + room.getId() + path).principal(who)
                .header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON));
    }

    private void connected(String connection, String uid, String... roles) {
        CallParticipant participant = new CallParticipant(CallTestStore.identityOf(uid), uid,
                roles.length == 0 ? Set.of("ROLE_STUDENT") : Set.of(roles));
        store.presence.rememberPass(participant);
        store.presence.joined(roomName, connection, participant);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> envelope() {
        ArgumentCaptor<Map<String, Object>> sent = ArgumentCaptor.forClass(Map.class);
        verify(store.galene, atLeastOnce()).publish(eq(roomName), sent.capture());
        return sent.getValue();
    }

    // Whether the envelope Spring last handed the pages marks this person's screen as on the display.
    @SuppressWarnings("unchecked")
    private Object onDisplay(String identity) {
        return ((Map<String, Object>) ((Map<String, Object>) envelope().get("people")).get(identity)).get("onDisplay");
    }

    @SuppressWarnings("unchecked")
    private List<String> asking() {
        return (List<String>) ((Map<String, Object>) envelope().get("display")).get("asking");
    }

    @Test
    void showingAStudentsScreenAsksThemFirst() throws Exception {
        connected("c-ada", "ada");

        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());

        assertEquals(List.of(new CallPresence.Shown(adaId, false)), store.presence.shown(roomName));
        assertEquals(false, onDisplay(adaId), "nothing shows before the student allows it");
        assertEquals(List.of(adaId), asking());
    }

    @Test
    void theStudentsAllowPutsTheirScreenOnTheDisplay() throws Exception {
        connected("c-ada", "ada");
        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());

        act(ada, "/display/allow")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pass.group").value("ocs/" + roomName + "/screen"));

        assertEquals(true, onDisplay(adaId));
        assertEquals(List.of(), asking());
    }

    @Test
    void nobodyCanAllowAScreenNobodyAskedFor() throws Exception {
        connected("c-ada", "ada");
        connected("c-grace", "grace");
        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());

        act(grace, "/display/allow")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("NOT_ASKED"));
        assertFalse(store.presence.isOnDisplay(roomName, adaId), "only Ada can allow Ada's");
    }

    @Test
    void theDisplayHoldsUpToItsMaximum() throws Exception {
        store.properties.getDisplay().setMaxShown(1);
        connected("c-ada", "ada");
        connected("c-grace", "grace");
        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());

        act(teacher, "/participants/" + graceId + "/show")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("DISPLAY_FULL"));
    }

    @Test
    void showOnlyTakesEveryOtherScreenOffAndAsksAgain() throws Exception {
        connected("c-ada", "ada");
        connected("c-grace", "grace");
        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());
        act(ada, "/display/allow").andExpect(status().isOk());

        act(teacher, "/participants/" + graceId + "/show-only").andExpect(status().isNoContent());

        assertEquals(List.of(new CallPresence.Shown(graceId, false)), store.presence.shown(roomName));
        verify(store.galene).kick(roomName + "/screen", adaId, "HIDDEN");
        assertEquals(false, onDisplay(adaId));
    }

    @Test
    void hidingTakesTheScreenOffAndAShowAfterItAsksAgain() throws Exception {
        connected("c-ada", "ada");
        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());
        act(ada, "/display/allow").andExpect(status().isOk());

        act(teacher, "/participants/" + adaId + "/hide").andExpect(status().isNoContent());

        verify(store.galene).kick(roomName + "/screen", adaId, "HIDDEN");
        assertEquals(List.of(), store.presence.shown(roomName));
        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());
        assertEquals(false, onDisplay(adaId), "every show asks again");
        assertEquals(List.of(adaId), asking());
    }

    @Test
    void theStudentTakesTheirOwnScreenOffOrSaysNotNow() throws Exception {
        connected("c-ada", "ada");
        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());

        act(ada, "/display/leave").andExpect(status().isNoContent());
        act(ada, "/display/leave").andExpect(status().isNoContent()); // nothing to take off: still fine

        assertEquals(List.of(), store.presence.shown(roomName));
        assertEquals(List.of(), asking());
    }

    @Test
    void leavingTheCallTakesTheScreenOffAndClearsTheAllow() throws Exception {
        store.presence.rememberPass(new CallParticipant(adaId, "ada", Set.of("ROLE_STUDENT")));
        store.connections.joined(roomName, "c-ada", adaId);
        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());
        act(ada, "/display/allow").andExpect(status().isOk());

        store.connections.left(roomName, "c-ada", adaId);
        store.connections.joined(roomName, "c-ada-2", adaId);

        assertEquals(List.of(), store.presence.shown(roomName), "a reload asks again");
        verify(store.galene).kick(roomName + "/screen", adaId, "LEFT");
        assertEquals(false, onDisplay(adaId));
    }

    @Test
    void aModeratorsOwnScreenShowsWithoutAsking() throws Exception {
        connected("c-mort", "mort", "ROLE_TEACHER");
        String mortId = CallTestStore.identityOf("mort");

        act(teacher, "/participants/" + mortId + "/show").andExpect(status().isNoContent());

        assertEquals(List.of(new CallPresence.Shown(mortId, true)), store.presence.shown(roomName));
    }

    @Test
    void showingSomeoneNotInTheCallIs404() throws Exception {
        act(teacher, "/participants/" + adaId + "/show")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("PARTICIPANT_NOT_FOUND"));
        act(teacher, "/participants/" + adaId + "/show-only")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("PARTICIPANT_NOT_FOUND"));

        assertEquals(List.of(), store.presence.shown(roomName));
    }

    @Test
    void onlyAModeratorPicksWhatTheDisplayShows() throws Exception {
        connected("c-ada", "ada");

        for (String action : List.of("show", "show-only", "hide")) {
            act(ada, "/participants/" + adaId + "/" + action)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        }

        assertEquals(List.of(), store.presence.shown(roomName));
    }

    @Test
    void takingAScreenOffAgainHandsThePagesTheEnvelopeAgain() throws Exception {
        connected("c-ada", "ada");
        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());
        // The envelope didn't reach the pages (Spring's connection to Galène dropped just then), so the
        // TV may still show Ada's screen, and the teacher presses again.
        when(store.galene.publish(eq(roomName), any())).thenReturn(false);
        act(teacher, "/participants/" + adaId + "/hide").andExpect(status().isNoContent());
        clearInvocations(store.galene);
        when(store.galene.publish(eq(roomName), any())).thenReturn(true);

        act(teacher, "/participants/" + adaId + "/hide").andExpect(status().isNoContent());

        assertEquals(false, onDisplay(adaId));
        verify(store.galene, never()).kick(anyString(), eq(adaId), eq("HIDDEN"));
    }

    @Test
    void theScreensEndWithTheCall() throws Exception {
        store.presence.rememberPass(new CallParticipant(adaId, "ada", Set.of("ROLE_STUDENT")));
        store.connections.joined(roomName, "c-ada", adaId);
        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());
        act(ada, "/display/allow").andExpect(status().isOk());

        act(teacher, "/end").andExpect(status().isNoContent());

        assertEquals(List.of(), store.presence.shown(roomName));
        assertFalse(store.presence.isOnDisplay(roomName, adaId));
    }

    @Test
    void underMeshTheListWorksAndAllowGivesNoPass() throws Exception {
        store = CallTestStore.mesh();
        Person adaPerson = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        store.group(12, "Binary Beasts", adaPerson);
        room = store.service.openFor(adaPerson, CallContextType.GROUP, "12", null);
        roomName = room.getRoomName();
        mvc = MockMvcBuilders.standaloneSetup(store.controller())
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
        connected("c-ada", "ada");

        act(teacher, "/participants/" + adaId + "/show").andExpect(status().isNoContent());
        act(ada, "/display/allow")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pass").doesNotExist());

        assertTrue(store.presence.isOnDisplay(roomName, adaId));
    }
}
