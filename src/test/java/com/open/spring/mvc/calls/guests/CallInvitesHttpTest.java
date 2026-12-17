package com.open.spring.mvc.calls.guests;

import static com.open.spring.mvc.calls.guests.GuestsTestStore.fromPage;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.security.CallKeys;
import com.open.spring.mvc.person.Person;

/**
 * The outside line's invites: only a moderator of the call invites a guest speaker, only with the releases
 * box ticked, for at most calls.guests.max-invite-minutes; the link's token is shown once and only its
 * SHA-256 is kept; a moderator revokes it; the guest page learns who it is for (invite-info) and nothing
 * more, and one address can only ask so often, whatever X-Real-IP or X-Forwarded-For it claims.
 */
class CallInvitesHttpTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private GuestsTestStore guests;
    private MockMvc mvc;
    private CallRoomEntity room;
    private UsernamePasswordAuthenticationToken teacher;
    private UsernamePasswordAuthenticationToken ada;

    @BeforeEach
    void setUp() {
        guests = new GuestsTestStore(new CallTestStore());
        Person adaPerson = guests.calls.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person mort = guests.calls.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        ada = CallTestStore.login(adaPerson);
        teacher = CallTestStore.login(mort);
        guests.calls.group(12, "CSA", adaPerson);
        room = guests.calls.service.openFor(mort, CallContextType.COURSE, "CSA", null);
        mvc = guests.mvc();
    }

    private ResultActions invite(UsernamePasswordAuthenticationToken who, String body) throws Exception {
        return mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/invites")).principal(who).content(body));
    }

    private static String body(String name, String organization, int minutes, boolean releases) {
        return "{\"guestName\":" + quote(name) + ",\"organization\":" + quote(organization) + ",\"minutes\":" + minutes
                + ",\"releasesOnFile\":" + releases + "}";
    }

    private static String quote(String text) {
        try {
            return JSON.writeValueAsString(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode created(String body) throws Exception {
        String answer = invite(teacher, body).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JSON.readTree(answer);
    }

    private ResultActions info(String token, String address) throws Exception {
        return mvc.perform(fromPage(post("/api/calls/guests/invite-info")).content("{\"token\":" + quote(token) + "}")
                .with(request -> {
                    request.setRemoteAddr(address);
                    return request;
                }));
    }

    @Test
    void aModeratorInvitesAGuestAndSeesTheLinksTokenOnceWhileOnlyItsHashIsKept() throws Exception {
        JsonNode answer = created(body("Dr. Rao", "UCSD", 45, true));
        String token = answer.get("token").asText();
        assertTrue(token.length() >= 40, "a long random token: " + token.length());
        assertEquals("Dr. Rao", answer.get("guestName").asText());
        assertEquals("UCSD", answer.get("organization").asText());
        CallGuestInviteEntity row = guests.invites().get(0);
        assertEquals(CallKeys.hash(token), row.getTokenHash(), "the table keeps the token's SHA-256");
        assertNotEquals(token, row.getTokenHash());
        assertEquals(Duration.ofMinutes(45), Duration.between(row.getStartsAt(), row.getEndsAt()));
        assertEquals(room.getId(), row.getRoomId());
        assertEquals("mort", row.getCreatedByUid());

        String listed = mvc.perform(fromPage(get("/api/calls/" + room.getId() + "/invites")).principal(teacher))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].guestName").value("Dr. Rao"))
                .andExpect(jsonPath("$[0].state").value("open"))
                .andReturn().getResponse().getContentAsString();
        assertFalse(listed.contains(token), "the list never shows the link again");
        assertFalse(listed.contains("token"), "nor any token field");
    }

    @Test
    void theReleasesBoxMustBeTicked() throws Exception {
        invite(teacher, body("Dr. Rao", "UCSD", 45, false))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("RELEASES_REQUIRED"));
        invite(teacher, "{\"guestName\":\"Dr. Rao\",\"minutes\":45}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("RELEASES_REQUIRED"));
        assertTrue(guests.invites().isEmpty());
    }

    @Test
    void anInviteIsForAtMostTheLongestTalkAndNamesItsGuest() throws Exception {
        invite(teacher, body("Dr. Rao", "UCSD", 91, true))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("INVITE_NOT_VALID"));
        invite(teacher, body("   ", "UCSD", 30, true))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("INVITE_NOT_VALID"));
        invite(teacher, body("x".repeat(61), "UCSD", 30, true))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("INVITE_NOT_VALID"));
        guests.settings.setMaxInviteMinutes(120);
        invite(teacher, body("Dr. Rao", "UCSD", 91, true)).andExpect(status().isOk());
    }

    @Test
    void aGuestsNameIsKeptAsTextWithNoControlCharacters() throws Exception {
        JsonNode answer = created(body("<img src=x onerror=alert(1)>\u0007", "<b>Org</b>", 30, true));
        assertEquals("<img src=x onerror=alert(1)>", answer.get("guestName").asText(), "markup stays text; the page never parses it");
        assertEquals("<b>Org</b>", answer.get("organization").asText());
    }

    @Test
    void onlyAModeratorInvitesListsOrRevokes() throws Exception {
        invite(ada, body("Dr. Rao", "UCSD", 30, true))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        mvc.perform(fromPage(get("/api/calls/" + room.getId() + "/invites")).principal(ada))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        long id = created(body("Dr. Rao", "UCSD", 30, true)).get("id").asLong();
        mvc.perform(fromPage(delete("/api/calls/invites/" + id)).principal(ada))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        mvc.perform(fromPage(delete("/api/calls/invites/" + id)).principal(teacher)).andExpect(status().isNoContent());
        assertNotNull(guests.invites().get(0).getRevokedAt());
    }

    @Test
    void whileGuestSpeakersAreOffNothingAnswers() throws Exception {
        guests.settings.setSpeakersEnabled(false);
        invite(teacher, body("Dr. Rao", "UCSD", 30, true))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("GUESTS_OFF"));
        info("anything", "10.0.0.5").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("GUESTS_OFF"));
    }

    @Test
    void theGuestPageLearnsWhoTheInviteIsForUntilItEndsOrIsRevoked() throws Exception {
        JsonNode answer = created(body("Dr. Rao", "UCSD", 30, true));
        String token = answer.get("token").asText();
        info(token, "10.0.0.5").andExpect(status().isOk())
                .andExpect(jsonPath("$.guestName").value("Dr. Rao"))
                .andExpect(jsonPath("$.organization").value("UCSD"))
                .andExpect(jsonPath("$.title").value("CSA"))
                .andExpect(jsonPath("$.media").value("galene"))
                .andExpect(jsonPath("$.token").doesNotExist());
        info("not-a-real-token", "10.0.0.5")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("INVITE_EXPIRED"));
        guests.calls.scheduler.advance(Duration.ofMinutes(31));
        info(token, "10.0.0.5").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("INVITE_EXPIRED"));
    }

    @Test
    void aRevokedInviteNoLongerOpens() throws Exception {
        JsonNode answer = created(body("Dr. Rao", "UCSD", 30, true));
        mvc.perform(fromPage(delete("/api/calls/invites/" + answer.get("id").asLong())).principal(teacher))
                .andExpect(status().isNoContent());
        info(answer.get("token").asText(), "10.0.0.5")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("INVITE_EXPIRED"));
    }

    @Test
    void anInviteCanStartLaterAndOpensAQuarterHourEarly() throws Exception {
        Instant later = guests.calls.scheduler.clock.instant().plus(Duration.ofHours(2));
        String body = "{\"guestName\":\"Dr. Rao\",\"startsAt\":\"" + later + "\",\"minutes\":30,\"releasesOnFile\":true}";
        JsonNode answer = created(body);
        info(answer.get("token").asText(), "10.0.0.5").andExpect(status().isOk())
                .andExpect(jsonPath("$.startsAt").value(later.toString()))
                .andExpect(jsonPath("$.opensAt").value(later.minus(Duration.ofMinutes(15)).toString()));
        mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/invites")).principal(teacher)
                        .content("{\"guestName\":\"Dr. Rao\",\"startsAt\":\"not a time\",\"minutes\":30,\"releasesOnFile\":true}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("INVITE_NOT_VALID"));
    }

    @Test
    void oneAddressCanOnlyAskSoOftenWhateverItClaimsToBe() throws Exception {
        for (int i = 0; i < CallGuestLimits.ADDRESS_BURST; i++) {
            mvc.perform(fromPage(post("/api/calls/guests/invite-info")).content("{\"token\":\"guess-" + i + "\"}")
                    .header("X-Real-IP", "203.0.113." + i)
                    .header("X-Forwarded-For", "203.0.113." + i)
                    .with(request -> {
                        request.setRemoteAddr("10.0.0.5");
                        return request;
                    })).andExpect(status().isNotFound());
        }
        mvc.perform(fromPage(post("/api/calls/guests/invite-info")).content("{\"token\":\"one-more\"}")
                        .header("X-Real-IP", "198.51.100.7")
                        .header("X-Forwarded-For", "198.51.100.7, 10.0.0.5")
                        .with(request -> {
                            request.setRemoteAddr("10.0.0.5");
                            return request;
                        }))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.reason").value("SLOW_DOWN"))
                .andExpect(header().exists("Retry-After"));
        // Another address still may; behind the school's proxy, X-Real-IP names it.
        info("from-elsewhere", "10.0.0.6").andExpect(status().isNotFound());
        mvc.perform(fromPage(post("/api/calls/guests/invite-info")).content("{\"token\":\"proxied\"}")
                        .header("X-Real-IP", "192.0.2.10")
                        .with(request -> {
                            request.setRemoteAddr("127.0.0.1");
                            return request;
                        }))
                .andExpect(status().isNotFound());
    }

    @Test
    void theGuestRoutesNeedAnOcsPage() throws Exception {
        mvc.perform(post("/api/calls/guests/invite-info").contentType("application/json").content("{\"token\":\"x\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("origin_rejected"));
    }
}
