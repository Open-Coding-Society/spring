package com.open.spring.mvc.calls.guests;

import static com.open.spring.mvc.calls.guests.GuestsTestStore.fromPage;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallSupervisor;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.lifecycle.CallLeft;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * A guest speaker joins on either transport only while a teacher is connected: with nobody else, or with
 * students and no teacher, they wait (409 WAITING_FOR_SUPERVISOR) and the page asks again. In the call they
 * are a supervised adult, never a moderator, named "Dr. Rao (UCSD)" in the room's guests section, and they go
 * back to waiting when the last teacher leaves; the invite's end or a revoke sends them out for good.
 */
class CallGuestJoinTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    static Stream<Arguments> transports() {
        return Stream.of(Arguments.of("galene"), Arguments.of("mesh"));
    }

    private GuestsTestStore guests;
    private MockMvc mvc;
    private CallRoomEntity room;
    private String roomName;
    private UsernamePasswordAuthenticationToken teacher;

    private void build(String transport) {
        guests = new GuestsTestStore("mesh".equals(transport) ? CallTestStore.mesh() : new CallTestStore());
        Person ada = guests.calls.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person mort = guests.calls.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        teacher = CallTestStore.login(mort);
        guests.calls.group(12, "CSA", ada);
        room = guests.calls.service.openFor(mort, CallContextType.COURSE, "CSA", null);
        roomName = room.getRoomName();
        mvc = guests.mvc();
    }

    private String invite(int minutes) throws Exception {
        String answer = mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/invites")).principal(teacher)
                        .content("{\"guestName\":\"Dr. Rao\",\"organization\":\"UCSD\",\"minutes\":" + minutes
                                + ",\"releasesOnFile\":true}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JSON.readTree(answer).get("token").asText();
    }

    private ResultActions join(String token) throws Exception {
        return mvc.perform(fromPage(post("/api/calls/guests/join")).content("{\"token\":\"" + token + "\"}")
                .with(request -> {
                    request.setRemoteAddr("10.0.0.5");
                    return request;
                }));
    }

    private JsonNode joined(String token) throws Exception {
        return JSON.readTree(join(token).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @ParameterizedTest
    @MethodSource("transports")
    void aGuestAloneWaitsForATeacher(String transport) throws Exception {
        build(transport);
        String token = invite(30);
        join(token).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("WAITING_FOR_SUPERVISOR"));
    }

    @ParameterizedTest
    @MethodSource("transports")
    void aGuestWithStudentsAndNoTeacherWaits(String transport) throws Exception {
        build(transport);
        String token = invite(30);
        guests.studentIn(roomName, "ada");
        join(token).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("WAITING_FOR_SUPERVISOR"));
    }

    @ParameterizedTest
    @MethodSource("transports")
    void withATeacherConnectedTheGuestGetsAPassAndIsNeverAModerator(String transport) throws Exception {
        build(transport);
        String token = invite(30);
        guests.teacherIn(roomName, "mort");
        guests.studentIn(roomName, "ada");
        JsonNode pass = joined(token);
        assertEquals(transport, pass.get("media").asText());
        assertFalse(pass.get("canModerate").asBoolean());
        String identity = pass.get("identity").asText();
        assertNotEquals(CallTestStore.identityOf("mort"), identity);
        assertTrue(identity.matches("[A-Za-z0-9_-]{1,64}"), identity);
        assertEquals(guests.invites().get(0).getEndsAt().toString(), pass.get("endsAt").asText());
        if ("galene".equals(transport)) {
            assertEquals("ocs/" + roomName, pass.get("group").asText());
            Claims claims = Jwts.parser().verifyWith(Keys.hmacShaKeyFor(Base64.getUrlDecoder().decode(CallTestStore.GALENE_KEY)))
                    .build().parseSignedClaims(pass.get("token").asText()).getPayload();
            assertEquals(identity, claims.getSubject());
            assertEquals(List.of("present", "message"), claims.get("permissions"), "a speaker may send their camera, screen and the call's fast frames");
            assertTrue(pass.get("key").isNull(), "Galène needs no guest key");
        } else {
            assertEquals(room.getId(), pass.get("callId").asLong());
            assertTrue(pass.get("key").asText().length() >= 40, "a key for the guest mesh routes");
            assertTrue(pass.get("iceServers").isArray());
        }
    }

    @ParameterizedTest
    @MethodSource("transports")
    void theGuestIsASupervisedAdultTheRulesKnow(String transport) throws Exception {
        build(transport);
        String token = invite(30);
        guests.teacherIn(roomName, "mort");
        String identity = joined(token).get("identity").asText();
        CallParticipant holder = guests.calls.presence.holderOf(identity);
        assertEquals(Set.of(CallRoles.GUEST), holder.roles());
        assertEquals(null, holder.uid(), "a guest is nobody's account");
    }

    @ParameterizedTest
    @MethodSource("transports")
    void theRoomNamesItsGuestsByTheirInvite(String transport) throws Exception {
        build(transport);
        String token = invite(30);
        guests.teacherIn(roomName, "mort");
        String identity = joined(token).get("identity").asText();
        guests.calls.presence.joined(roomName, "c-guest", guests.calls.presence.holderOf(identity));
        @SuppressWarnings("unchecked")
        Map<String, Object> section = (Map<String, Object>) new CallGuestSection(guests.speakers).stateFor(room).orElseThrow();
        assertEquals(Map.of("name", "Dr. Rao", "organization", "UCSD", "label", "Dr. Rao (UCSD)"), section.get(identity));
        assertEquals(Optional.of("Dr. Rao (UCSD)"), guests.speakers.labelIn(roomName, identity));
        assertEquals(Optional.empty(), guests.speakers.labelIn("another-room", identity), "only in the invite's room");
        assertEquals(Optional.empty(), guests.speakers.labelIn(roomName, CallTestStore.identityOf("mort")), "a person is no guest");
    }

    @ParameterizedTest
    @MethodSource("transports")
    void everyoneInTheCallSeesTheGuestNamedByTheirInvite(String transport) throws Exception {
        build(transport);
        String token = invite(30);
        guests.teacherIn(roomName, "mort");
        String identity = joined(token).get("identity").asText();
        guests.calls.presence.joined(roomName, "c-guest", guests.calls.presence.holderOf(identity));
        Map<?, ?> people = (Map<?, ?>) guests.calls.directory.current(roomName).get("people");
        assertEquals("Dr. Rao (UCSD)", ((Map<?, ?>) people.get(identity)).get("name"));
        assertEquals("mort", ((Map<?, ?>) people.get(CallTestStore.identityOf("mort"))).get("name"));
    }

    @Test
    void onGaleneTheGuestArrivingWithNoTeacherIsSentBackToWait() throws Exception {
        build("galene");
        String token = invite(30);
        CallParticipant mort = guests.teacherIn(roomName, "mort");
        String identity = joined(token).get("identity").asText();
        guests.calls.presence.left(roomName, "c-mort");
        guests.calls.media().joined(roomName, "c-guest", identity);
        // the arrival is refused, so the page goes back to its lobby and asks again
        verify(guests.calls.galene).kickConnection(eq(roomName), eq("c-guest"), eq(CallSupervisor.WAITING_FOR_SUPERVISOR));
        assertFalse(guests.calls.presence.isPresent(roomName, identity));
        assertTrue(mort.roles().contains(CallRoles.TEACHER));
    }

    @Test
    void onGaleneTheLastTeacherLeavingSendsTheGuestBackToWait() throws Exception {
        build("galene");
        String token = invite(30);
        CallParticipant mort = guests.teacherIn(roomName, "mort");
        String identity = joined(token).get("identity").asText();
        guests.calls.media().joined(roomName, "c-guest", identity);
        assertTrue(guests.calls.presence.isPresent(roomName, identity));
        guests.calls.presence.left(roomName, "c-mort");
        guests.speakers.someoneLeft(new CallLeft(room, mort, 0));
        verify(guests.calls.galene).kick(roomName, identity, CallSupervisor.WAITING_FOR_SUPERVISOR);
        join(token).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("WAITING_FOR_SUPERVISOR"));
    }

    @Test
    void anotherTeacherStillInKeepsTheGuest() throws Exception {
        build("galene");
        String token = invite(30);
        CallParticipant mort = guests.teacherIn(roomName, "mort");
        guests.teacherIn(roomName, "ms-lee");
        String identity = joined(token).get("identity").asText();
        guests.calls.media().joined(roomName, "c-guest", identity);
        guests.speakers.someoneLeft(new CallLeft(room, mort, 1));
        verify(guests.calls.galene, never()).kick(anyString(), eq(identity), anyString());
    }

    @Test
    void theInvitesEndSendsTheGuestOutForGood() throws Exception {
        build("galene");
        String token = invite(30);
        guests.teacherIn(roomName, "mort");
        String identity = joined(token).get("identity").asText();
        guests.calls.media().joined(roomName, "c-guest", identity);
        guests.calls.scheduler.advance(Duration.ofMinutes(31));
        verify(guests.calls.galene).kick(roomName, identity, "INVITE_EXPIRED");
        join(token).andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("INVITE_EXPIRED"));
    }

    @Test
    void aRevokeSendsTheGuestOutAtOnce() throws Exception {
        build("galene");
        String token = invite(30);
        guests.teacherIn(roomName, "mort");
        String identity = joined(token).get("identity").asText();
        guests.calls.media().joined(roomName, "c-guest", identity);
        long id = guests.invites().get(0).getId();
        mvc.perform(fromPage(delete("/api/calls/invites/" + id)).principal(teacher)).andExpect(status().isNoContent());
        verify(guests.calls.galene).kick(roomName, identity, "INVITE_EXPIRED");
    }

    @Test
    void aGuestCanNotJoinBeforeTheTalksDoorsOpen() throws Exception {
        build("galene");
        String later = guests.calls.scheduler.clock.instant().plus(Duration.ofHours(1)).toString();
        String answer = mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/invites")).principal(teacher)
                        .content("{\"guestName\":\"Dr. Rao\",\"startsAt\":\"" + later + "\",\"minutes\":30,\"releasesOnFile\":true}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = JSON.readTree(answer).get("token").asText();
        guests.teacherIn(roomName, "mort");
        join(token).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("INVITE_EARLY"));
        guests.calls.scheduler.advance(Duration.ofMinutes(46));
        join(token).andExpect(status().isOk());
    }
}
