package com.open.spring.mvc.calls.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallIdentity;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallScreenGroup;
import com.open.spring.mvc.calls.CallSupervisor;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.lifecycle.CallLeft;
import com.open.spring.mvc.person.Person;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * Every laptop is the screen: moderators open and close the lap screen; a laptop's watch pass is for the
 * room's screen subgroup only, with no permissions; staff may always watch, a mentor only with a teacher
 * in the call, students only when calls.watch.students-allowed is on and the lap screen is open; at most
 * calls.watch.max-per-room laptops; a mesh call has no subgroup (503). A mentor watching is named among
 * the adults, never counted as a student.
 */
class CallWatchHttpTest {

    private static final String ORIGIN = "http://localhost:4500";

    private CallTestStore store;
    private CallWatchProperties settings;
    private CallLapRooms lap;
    private CallWatchService watch;
    private CallLapPassGuard guard;
    private MockMvc mvc;
    private CallRoomEntity room;
    private String roomName;
    private UsernamePasswordAuthenticationToken teacher;
    private UsernamePasswordAuthenticationToken ada;
    private UsernamePasswordAuthenticationToken grace;
    private UsernamePasswordAuthenticationToken mentor;

    @BeforeEach
    void setUp() {
        build(new CallTestStore());
    }

    private void build(CallTestStore calls) {
        store = calls;
        Person adaPerson = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person gracePerson = store.person(2, "grace", "ROLE_USER", "ROLE_STUDENT");
        Person mentorPerson = store.person(3, "mia", "ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
        Person teacherPerson = store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        ada = CallTestStore.login(adaPerson);
        grace = CallTestStore.login(gracePerson);
        mentor = CallTestStore.login(mentorPerson);
        teacher = CallTestStore.login(teacherPerson);
        store.group(12, "Binary Beasts", adaPerson, gracePerson, mentorPerson);
        room = store.service.openFor(adaPerson, CallContextType.GROUP, "12", null);
        roomName = room.getRoomName();
        settings = new CallWatchProperties();
        lap = new CallLapRooms();
        watch = new CallWatchService(store.service, store.tokens, store.presence, store.directory, store.transport(),
                store.rules, store.properties, store.policy, settings, lap);
        guard = new CallLapPassGuard(watch);
        store.with(new CallLapSection(watch, store.properties)).with(guard);
        mvc = MockMvcBuilders.standaloneSetup(new CallWatchRestController(store.controller(), watch))
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
    }

    private ResultActions act(UsernamePasswordAuthenticationToken who, String path) throws Exception {
        return mvc.perform(post("/api/calls/" + room.getId() + path).principal(who)
                .header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON));
    }

    private CallParticipant teacherInCall() {
        CallParticipant mort = new CallParticipant(CallTestStore.identityOf("mort"), "mort", Set.of("ROLE_TEACHER"));
        store.presence.rememberPass(mort);
        store.presence.joined(roomName, "c-mort", mort);
        return mort;
    }

    private static String lapOf(String uid) {
        return CallIdentity.ofKind(CallWatchService.KIND, uid, CallTestStore.GALENE_KEY);
    }

    private static Claims claimsOf(String token) {
        return Jwts.parser().verifyWith(Keys.hmacShaKeyFor(Base64.getUrlDecoder().decode(CallTestStore.GALENE_KEY)))
                .build().parseSignedClaims(token).getPayload();
    }

    @Test
    void onlyModeratorsOpenAndCloseTheLapScreen() throws Exception {
        act(ada, "/lap/open").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        act(teacher, "/lap/open").andExpect(status().isNoContent());
        assertTrue(lap.isOpen(roomName));
        act(teacher, "/lap/close").andExpect(status().isNoContent());
        assertFalse(lap.isOpen(roomName));
    }

    @Test
    void staffWatchWithAPassForTheScreenSubgroupOnly() throws Exception {
        String response = act(teacher, "/watch").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var answer = new ObjectMapper().readTree(response);
        assertEquals("ocs/" + roomName + "/screen", answer.get("group").asText());
        Claims claims = claimsOf(answer.get("token").asText());
        assertEquals(Set.of(CallTestStore.GALENE_URL + "/group/ocs/" + roomName + "/screen/"), claims.getAudience());
        assertEquals(List.of(), claims.get("permissions"), "a laptop only watches");
        String identity = CallIdentity.ofKind(CallWatchService.KIND, "mort", CallTestStore.GALENE_KEY);
        assertEquals(identity, claims.getSubject(), "a name of its own, never the teacher's in the call");
    }

    @Test
    void studentsWaitForTheSettingAndForTheTeacherToOpenIt() throws Exception {
        act(ada, "/watch").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("WATCH_STAFF_ONLY"));
        settings.setStudentsAllowed(true);
        act(ada, "/watch").andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("WATCH_CLOSED"));
        act(teacher, "/lap/open").andExpect(status().isNoContent());
        act(ada, "/watch").andExpect(status().isOk());
    }

    @Test
    void closingSendsStudentsLaptopsOut() throws Exception {
        settings.setStudentsAllowed(true);
        act(teacher, "/lap/open").andExpect(status().isNoContent());
        act(ada, "/watch").andExpect(status().isOk());
        String adaLap = CallIdentity.ofKind(CallWatchService.KIND, "ada", CallTestStore.GALENE_KEY);
        store.presence.screenJoined(roomName, "lap-ada", adaLap);
        assertTrue(guard.admits(adaLap, roomName));
        act(teacher, "/lap/close").andExpect(status().isNoContent());
        verify(store.galene).kick(CallScreenGroup.of(roomName), adaLap, "WATCH_CLOSED");
        assertEquals(null, store.presence.watcherOf(adaLap));
        assertFalse(guard.admits(adaLap, roomName), "a pass it still holds gets nobody in");
        act(ada, "/watch").andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("WATCH_CLOSED"));
    }

    @Test
    void aLaptopsPassWorksOnlyInItsOwnRoom() throws Exception {
        act(teacher, "/watch").andExpect(status().isOk());
        assertTrue(guard.admits(lapOf("mort"), roomName));
        assertFalse(guard.admits(lapOf("mort"), "another-room"));
        assertTrue(guard.admits("a-pass-it-never-gave", "another-room"), "for the other guards");
    }

    @Test
    void aMentorsLaptopStopsWatchingWhenTheLastTeacherLeaves() throws Exception {
        CallParticipant mort = teacherInCall();
        act(mentor, "/watch").andExpect(status().isOk());
        store.presence.screenJoined(roomName, "lap-mia", lapOf("mia"));

        watch.someoneLeft(new CallLeft(room, mort, 1));
        assertTrue(guard.admits(lapOf("mia"), roomName), "another teacher is still in the call");
        watch.someoneLeft(new CallLeft(room, mort, 0));

        verify(store.galene).kick(CallScreenGroup.of(roomName), lapOf("mia"), CallSupervisor.WAITING_FOR_SUPERVISOR);
        assertFalse(guard.admits(lapOf("mia"), roomName));
    }

    @Test
    void atMostMaxPerRoomLaptops() throws Exception {
        settings.setStudentsAllowed(true);
        settings.setMaxPerRoom(1);
        act(teacher, "/lap/open").andExpect(status().isNoContent());
        act(ada, "/watch").andExpect(status().isOk());
        store.presence.screenJoined(roomName, "lap-ada", lapOf("ada"));
        act(grace, "/watch").andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("WATCH_FULL"));
        act(ada, "/watch").andExpect(status().isOk()); // the same laptop asking again is fine
    }

    @Test
    void aMentorWatchesOnlyWithATeacherInTheCallAndIsNamedNotCountedAsAStudent() throws Exception {
        act(mentor, "/watch").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("WAITING_FOR_SUPERVISOR"));
        teacherInCall();
        act(mentor, "/watch").andExpect(status().isOk());
        store.presence.screenJoined(roomName, "lap-mia", CallIdentity.ofKind(CallWatchService.KIND, "mia", CallTestStore.GALENE_KEY));
        @SuppressWarnings("unchecked")
        Map<String, Object> watchers = (Map<String, Object>) store.directory.current(roomName).get("watchers");
        @SuppressWarnings("unchecked")
        Map<String, Object> counts = (Map<String, Object>) watchers.get("counts");
        assertEquals(0, counts.get("students"));
        assertEquals(1, ((List<?>) watchers.get("named")).size());
    }

    @Test
    void theRoomsLapSectionSaysWhetherItIsOpenAndHowManyWatch() throws Exception {
        settings.setStudentsAllowed(true);
        act(teacher, "/lap/open").andExpect(status().isNoContent());
        act(ada, "/watch").andExpect(status().isOk());
        store.presence.screenJoined(roomName, "lap-ada", CallIdentity.ofKind(CallWatchService.KIND, "ada", CallTestStore.GALENE_KEY));
        assertEquals(Map.of("open", true, "watching", 1L), store.directory.current(roomName).get("lap"));
        List<?> destinations = (List<?>) ((Map<?, ?>) store.directory.current(roomName).get("display")).get("destinations");
        assertTrue(destinations.contains(CallWatchService.KIND));
    }

    @Test
    void aMeshCallHasNoScreenSubgroup() throws Exception {
        build(CallTestStore.mesh());
        act(teacher, "/watch").andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.reason").value("MEDIA_UNAVAILABLE"));
        act(teacher, "/lap/open").andExpect(status().isServiceUnavailable());
        assertFalse(store.directory.current(roomName).containsKey("lap"), "no lap section under mesh");
    }
}
