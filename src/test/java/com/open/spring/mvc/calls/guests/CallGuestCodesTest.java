package com.open.spring.mvc.calls.guests;

import static com.open.spring.mvc.calls.guests.GuestsTestStore.fromPage;
import static com.open.spring.mvc.calls.guests.GuestsTestStore.guestKey;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallScreenGroup;
import com.open.spring.mvc.calls.CallSupervisor;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.lifecycle.CallLeft;
import com.open.spring.mvc.calls.security.CallKeys;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * Silent Demo Night: a moderator of every booth room makes a door code (releases on file), shown once and
 * kept only as a SHA-256; with it a guest lists the event's booths and watches one booth's shown screens
 * through a pass for that room's screen subgroup only, with no permissions, only while a teacher is
 * connected there, at most calls.guests.max-per-room at a time. Guests are counted, never named; the last
 * teacher leaving, a revoke or the code's hours send them out. Galène only.
 */
class CallGuestCodesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private GuestsTestStore guests;
    private MockMvc mvc;
    private CallRoomEntity comms;
    private CallRoomEntity jarvis;
    private CallRoomEntity other;
    private UsernamePasswordAuthenticationToken teacher;
    private UsernamePasswordAuthenticationToken ada;

    private void build(CallTestStore calls) {
        guests = new GuestsTestStore(calls);
        Person adaPerson = guests.calls.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person niko = guests.calls.person(2, "niko", "ROLE_USER", "ROLE_STUDENT");
        Person mort = guests.calls.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        teacher = CallTestStore.login(mort);
        ada = CallTestStore.login(adaPerson);
        guests.calls.group(20, "OCS Comm and Cap", adaPerson);
        guests.calls.group(21, "Jarvis3000", niko);
        guests.calls.group(22, "Elsewhere", niko);
        comms = guests.calls.service.openFor(mort, CallContextType.GROUP, "20", null);
        jarvis = guests.calls.service.openFor(mort, CallContextType.GROUP, "21", null);
        other = guests.calls.service.openFor(mort, CallContextType.GROUP, "22", null);
        mvc = guests.mvc();
    }

    private ResultActions create(UsernamePasswordAuthenticationToken who, String body) throws Exception {
        return mvc.perform(fromPage(post("/api/calls/guest-codes")).principal(who).content(body));
    }

    private String codeBody(boolean releases) {
        return "{\"eventSlug\":\"booth-night\",\"roomIds\":[" + comms.getId() + "," + jarvis.getId() + "],\"hours\":3,"
                + "\"mediaReleaseOnFile\":" + releases + "}";
    }

    private JsonNode madeCode() throws Exception {
        String answer = create(teacher, codeBody(true)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JSON.readTree(answer);
    }

    private ResultActions booths(String principal) throws Exception {
        return mvc.perform(fromPage(post("/api/calls/guests/booths")).principal(guestKey(principal)).content("{}"));
    }

    private ResultActions watch(String principal, long roomId) throws Exception {
        return mvc.perform(fromPage(post("/api/calls/guests/watch")).principal(guestKey(principal))
                .content("{\"roomId\":" + roomId + "}"));
    }

    @Test
    void onePhoneCanOnlyAskForTheBoothsSoOften() throws Exception {
        build(new CallTestStore());
        String principal = "code:" + madeCode().get("id").asLong();
        for (int i = 0; i < CallGuestLimits.BOOTH_BURST; i++) {
            mvc.perform(fromPage(post("/api/calls/guests/booths")).principal(guestKey(principal)).content("{}")
                    .header("X-Forwarded-For", "203.0.113." + i)
                    .with(request -> {
                        request.setRemoteAddr("10.0.0.9");
                        return request;
                    })).andExpect(status().isOk());
        }
        mvc.perform(fromPage(post("/api/calls/guests/booths")).principal(guestKey(principal)).content("{}")
                        .with(request -> {
                            request.setRemoteAddr("10.0.0.9");
                            return request;
                        }))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.reason").value("SLOW_DOWN"));
    }

    @Test
    void aModeratorMakesADoorCodeShownOnceAndKeptAsAHash() throws Exception {
        build(new CallTestStore());
        JsonNode code = madeCode();
        String typed = code.get("code").asText();
        assertTrue(typed.matches("[A-HJ-NP-Z2-9]{8}"), "eight letters and digits nobody misreads: " + typed);
        CallGuestCodeEntity row = guests.codes().get(0);
        assertEquals(CallKeys.hash(typed), row.getCodeHash());
        assertNotEquals(typed, row.getCodeHash());
        assertNotNull(row.getAttestedAt(), "who attested the releases, and when");
        assertEquals(Duration.ofHours(3), Duration.between(row.getCreatedAt(), row.getExpiresAt()));
        String listed = mvc.perform(fromPage(get("/api/calls/guest-codes")).principal(teacher))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].eventSlug").value("booth-night"))
                .andReturn().getResponse().getContentAsString();
        assertFalse(listed.contains(typed), "the list never shows the code again");
    }

    @Test
    void aModeratorListsOneEventsCodes() throws Exception {
        build(new CallTestStore());
        madeCode();
        create(teacher, codeBody(true).replace("booth-night", "open-house")).andExpect(status().isOk());
        mvc.perform(fromPage(get("/api/calls/guest-codes?event=open-house")).principal(teacher))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].eventSlug").value("open-house"));
        mvc.perform(fromPage(get("/api/calls/guest-codes")).principal(teacher))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void aDoorCodeNeedsTheReleasesBoxTheSwitchAndAModerator() throws Exception {
        build(new CallTestStore());
        create(teacher, codeBody(false)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("RELEASES_REQUIRED"));
        create(ada, codeBody(true)).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        create(teacher, "{\"eventSlug\":\"Booth Night!\",\"roomIds\":[" + comms.getId() + "],\"mediaReleaseOnFile\":true}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("CODE_NOT_VALID"));
        create(teacher, "{\"eventSlug\":\"booth-night\",\"roomIds\":[],\"mediaReleaseOnFile\":true}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("CODE_NOT_VALID"));
        create(teacher, "{\"eventSlug\":\"booth-night\",\"roomIds\":[" + comms.getId() + "],\"hours\":5,\"mediaReleaseOnFile\":true}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("CODE_NOT_VALID"));
        guests.settings.setWatchEnabled(false);
        create(teacher, codeBody(true)).andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("GUESTS_OFF"));
        assertEquals(Optional.of("GUESTS_OFF"), guests.codeKeys.disabledReason());
    }

    @Test
    void theDoorCodeBecomesItsPrincipalOnlyWhileItLasts() throws Exception {
        build(new CallTestStore());
        String typed = madeCode().get("code").asText();
        long id = guests.codes().get(0).getId();
        assertEquals(Set.of("/api/calls/guests/booths", "/api/calls/guests/watch"), guests.codeKeys.paths());
        assertEquals(CallRoles.GUEST, guests.codeKeys.role());
        assertEquals("CODE_EXPIRED", guests.codeKeys.refusedReason());
        assertEquals(Optional.of("code:" + id), guests.codeKeys.principalFor(typed));
        assertEquals(Optional.of("code:" + id), guests.codeKeys.principalFor(typed.toLowerCase()), "typed in any case");
        assertEquals(Optional.empty(), guests.codeKeys.principalFor("WRONGONE"));
        guests.calls.scheduler.advance(Duration.ofHours(3).plusSeconds(1));
        assertEquals(Optional.empty(), guests.codeKeys.principalFor(typed));
    }

    @Test
    void aRevokedCodeStopsAtOnce() throws Exception {
        build(new CallTestStore());
        String typed = madeCode().get("code").asText();
        long id = guests.codes().get(0).getId();
        mvc.perform(fromPage(delete("/api/calls/guest-codes/" + id)).principal(ada))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        mvc.perform(fromPage(delete("/api/calls/guest-codes/" + id)).principal(teacher)).andExpect(status().isNoContent());
        assertEquals(Optional.empty(), guests.codeKeys.principalFor(typed));
    }

    @Test
    void aGuestListsTheEventsBoothsWithWhatEachIsDoing() throws Exception {
        build(new CallTestStore());
        madeCode();
        String principal = "code:" + guests.codes().get(0).getId();
        guests.teacherIn(comms.getRoomName(), "mort");
        guests.studentIn(comms.getRoomName(), "ada");
        booths(principal).andExpect(status().isOk())
                .andExpect(jsonPath("$.eventSlug").value("booth-night"))
                .andExpect(jsonPath("$.media").value("galene"))
                .andExpect(jsonPath("$.booths.length()").value(2))
                .andExpect(jsonPath("$.booths[0].roomId").value(comms.getId()))
                .andExpect(jsonPath("$.booths[0].title").value("OCS Comm and Cap"))
                .andExpect(jsonPath("$.booths[0].live").value(true))
                .andExpect(jsonPath("$.booths[0].teacher").value(true))
                .andExpect(jsonPath("$.booths[1].title").value("Jarvis3000"))
                .andExpect(jsonPath("$.booths[1].live").value(false));
    }

    @Test
    void aGuestWatchesOneBoothsScreensWithAPassForThatSubgroupOnly() throws Exception {
        build(new CallTestStore());
        madeCode();
        String principal = "code:" + guests.codes().get(0).getId();
        guests.teacherIn(comms.getRoomName(), "mort");
        String answer = watch(principal, comms.getId()).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode pass = JSON.readTree(answer);
        assertEquals("ocs/" + comms.getRoomName() + "/screen", pass.get("group").asText());
        assertFalse(pass.get("canModerate").asBoolean());
        Claims claims = Jwts.parser().verifyWith(Keys.hmacShaKeyFor(Base64.getUrlDecoder().decode(CallTestStore.GALENE_KEY)))
                .build().parseSignedClaims(pass.get("token").asText()).getPayload();
        assertEquals(List.of(), claims.get("permissions"), "a guest only watches");
        String identity = claims.getSubject();
        assertTrue(guests.calls.presence.isDevice(identity), "a booth guest is a watcher, not a person in the call");
        assertTrue(guests.codes.admits(identity, comms.getRoomName()), "its pass works in its booth while a teacher is there");
        assertFalse(guests.codes.admits(identity, jarvis.getRoomName()), "its pass is for one room");
    }

    @Test
    void aBoothWithNoTeacherCanNotBeWatched() throws Exception {
        build(new CallTestStore());
        madeCode();
        String principal = "code:" + guests.codes().get(0).getId();
        guests.studentIn(comms.getRoomName(), "ada");
        watch(principal, comms.getId()).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("WAITING_FOR_SUPERVISOR"));
    }

    @Test
    void onlyTheCodesBoothsCanBeWatched() throws Exception {
        build(new CallTestStore());
        madeCode();
        guests.teacherIn(other.getRoomName(), "mort");
        watch("code:" + guests.codes().get(0).getId(), other.getId())
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_BOOTH"));
    }

    @Test
    void aBoothTakesAtMostMaxPerRoomGuestsWhoAreCountedNeverNamed() throws Exception {
        build(new CallTestStore());
        guests.settings.setMaxPerRoom(2);
        madeCode();
        String principal = "code:" + guests.codes().get(0).getId();
        String roomName = comms.getRoomName();
        guests.teacherIn(roomName, "mort");
        for (int i = 0; i < 2; i++) {
            String answer = watch(principal, comms.getId()).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            String identity = Jwts.parser().verifyWith(Keys.hmacShaKeyFor(Base64.getUrlDecoder().decode(CallTestStore.GALENE_KEY)))
                    .build().parseSignedClaims(JSON.readTree(answer).get("token").asText()).getPayload().getSubject();
            guests.calls.presence.screenJoined(roomName, "s-" + i, identity);
        }
        watch(principal, comms.getId()).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("WATCH_FULL"));
        @SuppressWarnings("unchecked")
        Map<String, Object> watchers = (Map<String, Object>) guests.calls.directory.current(roomName).get("watchers");
        assertEquals(Map.of("students", 0, "guests", 2), watchers.get("counts"));
        assertEquals(List.of(), watchers.get("named"));
    }

    @Test
    void theLastTeacherLeavingSendsBoothGuestsOut() throws Exception {
        build(new CallTestStore());
        madeCode();
        String principal = "code:" + guests.codes().get(0).getId();
        String roomName = comms.getRoomName();
        CallParticipant mort = guests.teacherIn(roomName, "mort");
        String answer = watch(principal, comms.getId()).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String identity = Jwts.parser().verifyWith(Keys.hmacShaKeyFor(Base64.getUrlDecoder().decode(CallTestStore.GALENE_KEY)))
                .build().parseSignedClaims(JSON.readTree(answer).get("token").asText()).getPayload().getSubject();
        guests.calls.presence.screenJoined(roomName, "s-1", identity);
        guests.calls.presence.left(roomName, "c-mort");
        guests.codes.someoneLeft(new CallLeft(comms, mort, 0));
        verify(guests.calls.galene).kick(CallScreenGroup.of(roomName), identity, CallSupervisor.WAITING_FOR_SUPERVISOR);
        assertFalse(guests.codes.admits(identity, roomName), "and its pass no longer works there");
    }

    @Test
    void whenTheCodeRunsOutItsBoothGuestsStopWatching() throws Exception {
        build(new CallTestStore());
        madeCode();
        String principal = "code:" + guests.codes().get(0).getId();
        String roomName = comms.getRoomName();
        guests.teacherIn(roomName, "mort");
        String answer = watch(principal, comms.getId()).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String identity = Jwts.parser().verifyWith(Keys.hmacShaKeyFor(Base64.getUrlDecoder().decode(CallTestStore.GALENE_KEY)))
                .build().parseSignedClaims(JSON.readTree(answer).get("token").asText()).getPayload().getSubject();
        guests.calls.presence.screenJoined(roomName, "s-1", identity);
        guests.calls.scheduler.advance(Duration.ofHours(3).plusSeconds(1));
        verify(guests.calls.galene).kick(CallScreenGroup.of(roomName), identity, "CODE_EXPIRED");
        assertFalse(guests.codes.admits(identity, roomName));
    }

    @Test
    void underMeshTheBoothsListButNobodyWatches() throws Exception {
        build(CallTestStore.mesh());
        madeCode();
        String principal = "code:" + guests.codes().get(0).getId();
        guests.teacherIn(comms.getRoomName(), "mort");
        booths(principal).andExpect(status().isOk()).andExpect(jsonPath("$.media").value("mesh"));
        watch(principal, comms.getId()).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.reason").value("MEDIA_UNAVAILABLE"));
    }

    @Test
    void aPrincipalThatIsNoDoorCodeIsRefused() throws Exception {
        build(new CallTestStore());
        booths("code:77").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.reason").value("CODE_EXPIRED"));
        booths("guest:1").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.reason").value("CODE_EXPIRED"));
    }
}
