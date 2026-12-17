package com.open.spring.mvc.calls.pairing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallScreenGroup;
import com.open.spring.mvc.calls.CallState;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.security.CallKeys;
import com.open.spring.mvc.person.Person;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * Pairing a classroom TV with a code, end to end over HTTP: the TV gets a code and a key with no login,
 * a teacher types the code on their phone, the TV's key then asks what to show, and the teacher renames,
 * moves, renews or unpairs it. Every bad code is the same 404, and only hashes of the code and key are kept.
 */
class CallDisplayPairingHttpTest {

    private static final String ORIGIN = "http://localhost:4500";
    private static final ObjectMapper JSON = new ObjectMapper();

    private CallTestStore store;
    private PairingTestStore pairing;
    private MockMvc mvc;
    private Person teacher;
    private Person otherTeacher;
    private Person admin;
    private Person ada;

    @BeforeEach
    void setUp() {
        use(new CallTestStore());
    }

    private void use(CallTestStore calls) {
        store = calls;
        pairing = new PairingTestStore(store);
        mvc = pairing.mvc();
        ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        teacher = store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        otherTeacher = store.person(5, "grace", "ROLE_USER", "ROLE_TEACHER");
        admin = store.person(6, "root", "ROLE_USER", "ROLE_ADMIN");
        store.group(12, "Binary Beasts", ada, teacher);
        store.group(20, "CSA", ada);
    }

    // ---- requests ----

    private static MockHttpServletRequestBuilder page(MockHttpServletRequestBuilder request) {
        return request.header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON);
    }

    private ResultActions codes(String address) throws Exception {
        return mvc.perform(page(post("/api/calls/displays/codes")).with(request -> {
            request.setRemoteAddr(address);
            return request;
        }));
    }

    private JsonNode code() throws Exception {
        return read(codes("203.0.113.9").andExpect(status().isOk()));
    }

    private ResultActions pass(String key, boolean join) throws Exception {
        MockHttpServletRequestBuilder request = page(post("/api/calls/displays/pass"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + key);
        return mvc.perform(join ? request.param("join", "1") : request);
    }

    private ResultActions claim(Person who, String code, String type, String key, String extra) throws Exception {
        String body = "{\"code\":\"" + code + "\",\"contextType\":\"" + type + "\",\"contextKey\":\"" + key + "\"" + extra + "}";
        return mvc.perform(page(post("/api/calls/displays/claim")).principal(login(who)).content(body));
    }

    private ResultActions list(Person who) throws Exception {
        return mvc.perform(page(get("/api/calls/displays")).principal(login(who)));
    }

    private ResultActions change(Person who, long id, String body) throws Exception {
        return mvc.perform(page(put("/api/calls/displays/" + id)).principal(login(who)).content(body));
    }

    private ResultActions unpair(Person who, long id) throws Exception {
        return mvc.perform(page(delete("/api/calls/displays/" + id)).principal(login(who)));
    }

    private static UsernamePasswordAuthenticationToken login(Person person) {
        return CallTestStore.login(person);
    }

    private static JsonNode read(ResultActions result) throws Exception {
        return JSON.readTree(result.andReturn().getResponse().getContentAsString());
    }

    /** A TV paired by mort with group 12's room; returns its key. */
    private String pairedTv() throws Exception {
        JsonNode tv = code();
        claim(teacher, tv.get("code").asText(), "GROUP", "12", ",\"name\":\"Room 210 TV\"").andExpect(status().isOk());
        return tv.get("deviceKey").asText();
    }

    private CallRoomEntity groupRoom() {
        return store.rooms.findByContextTypeAndContextKey(CallContextType.GROUP, "12").orElseThrow();
    }

    private static Claims tokenClaims(String token) {
        return Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(Base64.getUrlDecoder().decode(CallTestStore.GALENE_KEY)))
                .build().parseSignedClaims(token).getPayload();
    }

    // ---- a code for a TV ----

    @Test
    void aTvWithNoLoginGetsACodeAndAKeyAndOnlyTheirHashesAreKept() throws Exception {
        Instant now = store.scheduler.clock.instant();

        JsonNode tv = code();

        String code = tv.get("code").asText();
        String key = tv.get("deviceKey").asText();
        assertEquals(6, code.length());
        assertEquals(43, key.length());
        assertEquals(now.plus(Duration.ofMinutes(10)).toString(), tv.get("codeExpiresAt").asText());
        assertEquals(2, tv.get("passPollSeconds").asInt());
        CallDisplayClaimEntity row = pairing.rows().get(0);
        assertEquals(CallKeys.hash(code), row.getCodeHash());
        assertEquals(CallKeys.hash(key), row.getSecretHash());
        assertNull(row.getClaimedAt());
    }

    @Test
    void codesAreForThePagesOnly() throws Exception {
        mvc.perform(post("/api/calls/displays/codes").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("origin_rejected"));
    }

    @Test
    void everyRouteAnswersPairingDisabledWhilePairingIsOff() throws Exception {
        String key = pairedTv();
        long id = pairing.rows().get(0).getId();
        store.properties.getDisplay().setPairingEnabled(false);

        codes("203.0.113.9").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("pairing_disabled"));
        pass(key, false).andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("pairing_disabled"));
        claim(teacher, "K7M2QX", "GROUP", "12", "").andExpect(jsonPath("$.reason").value("pairing_disabled"));
        list(teacher).andExpect(jsonPath("$.reason").value("pairing_disabled"));
        change(teacher, id, "{\"name\":\"x\"}").andExpect(jsonPath("$.reason").value("pairing_disabled"));
        unpair(teacher, id).andExpect(jsonPath("$.reason").value("pairing_disabled"));
        assertEquals(Optional.of("pairing_disabled"), pairing.keyRoute.disabledReason());

        store.properties.setEnabled(false);
        codes("203.0.113.9").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("calls_disabled"));
        assertEquals(Optional.of("calls_disabled"), pairing.keyRoute.disabledReason());
    }

    @Test
    void oneAddressOpensAtMostTwentyCodesInACodesLife() throws Exception {
        for (int i = 0; i < 20; i++) {
            codes("203.0.113.9").andExpect(status().isOk());
        }

        codes("203.0.113.9").andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.reason").value("TOO_MANY_CODES"));
        codes("203.0.113.10").andExpect(status().isOk());
        store.scheduler.advance(Duration.ofMinutes(10));
        codes("203.0.113.9").andExpect(status().isOk());
    }

    @Test
    void behindTheProxyEachSchoolAddressHasItsOwnCap() throws Exception {
        for (int i = 0; i < 20; i++) {
            mvc.perform(page(post("/api/calls/displays/codes")).header("X-Real-IP", "198.51.100.1")
                    .with(request -> {
                        request.setRemoteAddr("127.0.0.1");
                        return request;
                    })).andExpect(status().isOk());
        }
        mvc.perform(page(post("/api/calls/displays/codes")).header("X-Real-IP", "198.51.100.1")
                .with(request -> {
                    request.setRemoteAddr("127.0.0.1");
                    return request;
                })).andExpect(status().isTooManyRequests());
        mvc.perform(page(post("/api/calls/displays/codes")).header("X-Real-IP", "198.51.100.2")
                .with(request -> {
                    request.setRemoteAddr("127.0.0.1");
                    return request;
                })).andExpect(status().isOk());
        // Anyone else's X-Real-IP is their own word only: the cap counts their address.
        for (int i = 0; i < 20; i++) {
            mvc.perform(page(post("/api/calls/displays/codes")).header("X-Real-IP", "192.0.2." + i)
                    .with(request -> {
                        request.setRemoteAddr("203.0.113.50");
                        return request;
                    })).andExpect(status().isOk());
        }
        mvc.perform(page(post("/api/calls/displays/codes")).header("X-Real-IP", "192.0.2.99")
                .with(request -> {
                    request.setRemoteAddr("203.0.113.50");
                    return request;
                })).andExpect(status().isTooManyRequests());
    }

    @Test
    void allTheCodesWaitingTogetherAreCapped() throws Exception {
        store.properties.getDisplay().setOpenCodesMax(3);
        codes("203.0.113.1").andExpect(status().isOk());
        codes("203.0.113.2").andExpect(status().isOk());
        codes("203.0.113.3").andExpect(status().isOk());

        codes("203.0.113.4").andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.reason").value("TOO_MANY_CODES"));
    }

    // ---- pairing ----

    @Test
    void aTvWaitsUntilATeacherTypesItsCode() throws Exception {
        JsonNode tv = code();

        pass(tv.get("deviceKey").asText(), false).andExpect(status().isOk())
                .andExpect(jsonPath("$.waiting").value(true))
                .andExpect(jsonPath("$.codeExpiresAt").value(tv.get("codeExpiresAt").asText()));
    }

    @Test
    void aTeacherPairsATvWithARoomUntilTheEndOfTheSchoolDay() throws Exception {
        JsonNode tv = code();

        JsonNode screen = read(claim(teacher, tv.get("code").asText().toLowerCase(), "GROUP", "12",
                ",\"name\":\"Room 210 TV\",\"keepPaired\":\"TODAY\"").andExpect(status().isOk()));

        assertEquals("Room 210 TV", screen.get("name").asText());
        assertEquals("GROUP", screen.get("room").get("contextType").asText());
        assertEquals("12", screen.get("room").get("contextKey").asText());
        assertEquals("Binary Beasts", screen.get("room").get("title").asText());
        assertTrue(screen.get("mine").asBoolean());
        // 04:00 in Los Angeles: twelve hours, so 4 PM, comes before the night's clean-up at 03:30
        assertEquals("2026-11-23T00:00:00Z", screen.get("expiresAt").asText());
        pass(tv.get("deviceKey").asText(), false).andExpect(status().isOk())
                .andExpect(jsonPath("$.waiting").value(false))
                .andExpect(jsonPath("$.media").value("galene"))
                .andExpect(jsonPath("$.screen.name").value("Room 210 TV"))
                .andExpect(jsonPath("$.room.name").value("Binary Beasts"))
                .andExpect(jsonPath("$.room.live").value(false))
                .andExpect(jsonPath("$.pass").doesNotExist());
    }

    @Test
    void aPairedTvJoiningALiveCallGetsAWatchPassForTheScreenSubgroupOnly() throws Exception {
        String key = pairedTv();
        CallRoomEntity room = groupRoom();
        room.setState(CallState.LIVE);
        store.scheduler.advance(Duration.ofSeconds(2));

        JsonNode answer = read(pass(key, true).andExpect(status().isOk()));

        String screenGroup = CallScreenGroup.of(room.getRoomName());
        assertEquals("ocs/" + screenGroup, answer.get("pass").get("group").asText());
        Claims claims = tokenClaims(answer.get("pass").get("token").asText());
        String identity = pairing.claims.identityOf(pairing.rows().get(0));
        assertEquals(identity, claims.getSubject());
        assertEquals(Set.of(CallTestStore.GALENE_URL + "/group/ocs/" + screenGroup + "/"), claims.getAudience());
        assertEquals(List.of(), claims.get("permissions"));
        assertTrue(store.presence.isDisplay(identity));
        verify(store.galene).ready(screenGroup);
    }

    @Test
    void onAMeshCallTheTvIsToldSoAndGetsNoPass() throws Exception {
        use(CallTestStore.mesh());
        String key = pairedTv();
        groupRoom().setState(CallState.LIVE);

        pass(key, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.waiting").value(false))
                .andExpect(jsonPath("$.media").value("mesh"))
                .andExpect(jsonPath("$.pass").doesNotExist());
    }

    @Test
    void everyBadCodeIsTheSameNotFound() throws Exception {
        JsonNode used = code();
        claim(teacher, used.get("code").asText(), "GROUP", "12", "").andExpect(status().isOk());
        JsonNode late = code();
        String spare = "23456789ABCDEFGHJKMNPQRSTUVWXYZ".chars()
                .mapToObj(c -> String.valueOf((char) c).repeat(6))
                .filter(candidate -> pairing.rows().stream().noneMatch(row -> row.getCodeHash().equals(CallKeys.hash(candidate))))
                .findFirst().orElseThrow();

        claim(teacher, used.get("code").asText(), "GROUP", "12", "").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("CODE_NOT_VALID"));
        claim(teacher, spare, "GROUP", "12", "").andExpect(jsonPath("$.reason").value("CODE_NOT_VALID"));
        claim(teacher, "K7M2Q0", "GROUP", "12", "").andExpect(jsonPath("$.reason").value("CODE_NOT_VALID"));
        claim(teacher, "", "GROUP", "12", "").andExpect(jsonPath("$.reason").value("CODE_NOT_VALID"));
        store.scheduler.advance(Duration.ofMinutes(10));
        claim(teacher, late.get("code").asText(), "GROUP", "12", "").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("CODE_NOT_VALID"));
    }

    @Test
    void onlyAModeratorPairsAndNeverWithADirectMessage() throws Exception {
        JsonNode tv = code();
        store.conversation(30, teacher, ada);

        claim(ada, tv.get("code").asText(), "GROUP", "12", "").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        claim(teacher, tv.get("code").asText(), "DM", "30", "").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("DM_HAS_NO_DISPLAY"));
        assertNull(pairing.rows().get(0).getClaimedAt());
    }

    @Test
    void keepPairedIsTodayUnlessTheSettingAllowsMore() throws Exception {
        JsonNode tv = code();

        claim(teacher, tv.get("code").asText(), "GROUP", "12", ",\"keepPaired\":\"WEEK\"")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("KEEP_PAIRED_NOT_ALLOWED"));
        claim(teacher, tv.get("code").asText(), "GROUP", "12", ",\"keepPaired\":\"today\"").andExpect(status().isOk());
    }

    @Test
    void aScreensNameIsShortPlainTextOrTheRoomsName() throws Exception {
        JsonNode tv = code();
        String code = tv.get("code").asText();

        claim(teacher, code, "GROUP", "12", ",\"name\":\"" + "x".repeat(61) + "\"").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("NAME_NOT_VALID"));
        claim(teacher, code, "GROUP", "12", ",\"name\":\"Room\\n210\"").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("NAME_NOT_VALID"));
        claim(teacher, code, "GROUP", "12", ",\"name\":\"   \"").andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Binary Beasts"));
    }

    // ---- a teacher's screens ----

    @Test
    void aTeacherSeesTheirScreensAndTheRoomsTheyCanPairFromOneQuery() throws Exception {
        pairedTv();
        store.scheduler.advance(Duration.ofMinutes(1));
        JsonNode second = code();
        claim(teacher, second.get("code").asText(), "COURSE", "CSA", "").andExpect(status().isOk());
        JsonNode hers = code();
        claim(otherTeacher, hers.get("code").asText(), "GROUP", "12", "").andExpect(status().isOk());
        clearInvocations(store.groups);

        JsonNode mine = read(list(teacher).andExpect(status().isOk()));

        assertEquals(2, mine.get("screens").size());
        assertEquals("CSA", mine.get("screens").get(0).get("name").asText(), "newest first");
        assertEquals("Room 210 TV", mine.get("screens").get(1).get("name").asText());
        assertTrue(mine.get("screens").get(1).get("lastStatus").isNull());
        assertEquals(List.of("COURSE:CSA", "COURSE:CSP", "GROUP:12"), roomKeys(mine.get("rooms")));
        assertEquals("[\"TODAY\"]", mine.get("keepPairedOptions").toString());
        verify(store.groups, times(1)).findGroupsByPersonId(4L);
        verify(store.groups, never()).findByName(anyString());
    }

    private static List<String> roomKeys(JsonNode rooms) {
        List<String> keys = new java.util.ArrayList<>();
        rooms.forEach(room -> keys.add(room.get("contextType").asText() + ":" + room.get("contextKey").asText()));
        return keys;
    }

    @Test
    void theOwnerOrAnAdminRenamesMovesAndRenewsAScreen() throws Exception {
        String key = pairedTv();
        long id = pairing.rows().get(0).getId();
        CallRoomEntity before = groupRoom();
        String identity = pairing.claims.identityOf(pairing.row(id));

        change(otherTeacher, id, "{\"name\":\"Mine now\"}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_YOURS"));
        change(teacher, id, "{\"name\":\"Back wall\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Back wall"));
        change(admin, id, "{\"contextType\":\"COURSE\",\"contextKey\":\"CSA\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.room.contextKey").value("CSA"));
        verify(store.galene).kick(CallScreenGroup.of(before.getRoomName()), identity, "MOVED");
        verify(store.galene).kick(before.getRoomName(), identity, "MOVED");
        store.scheduler.advance(Duration.ofHours(3));
        change(teacher, id, "{\"renew\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.expiresAt").value("2026-11-23T03:00:00Z"));
        pass(key, false).andExpect(jsonPath("$.room.name").value("CSA"));
    }

    @Test
    void unpairingSendsTheTvBackToACode() throws Exception {
        String key = pairedTv();
        long id = pairing.rows().get(0).getId();
        String identity = pairing.claims.identityOf(pairing.row(id));
        CallRoomEntity room = groupRoom();

        unpair(otherTeacher, id).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_YOURS"));
        unpair(teacher, id).andExpect(status().isNoContent());

        assertNotNull(pairing.row(id).getRevokedAt());
        verify(store.galene).kick(room.getRoomName(), identity, "UNPAIRED");
        verify(store.galene).kick(CallScreenGroup.of(room.getRoomName()), identity, "UNPAIRED");
        store.scheduler.advance(Duration.ofSeconds(2));
        pass(key, false).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.reason").value("UNPAIRED"));
        assertEquals(Optional.empty(), pairing.keyRoute.principalFor(key));
        unpair(teacher, id).andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("SCREEN_NOT_FOUND"));
    }

    @Test
    void anAdminMayUnpairAnyScreen() throws Exception {
        pairedTv();

        unpair(admin, pairing.rows().get(0).getId()).andExpect(status().isNoContent());
    }

    // ---- the TV's key ----

    @Test
    void aTvAsksForItsPassAtMostEveryTwoSeconds() throws Exception {
        String key = pairedTv();
        pass(key, false).andExpect(status().isOk());

        pass(key, false).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.reason").value("SLOW_DOWN"))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "2"));
        store.scheduler.advance(Duration.ofMillis(1750));
        pass(key, false).andExpect(status().isOk());
    }

    @Test
    void theKeyRouteNamesTheTvAndNothingElse() throws Exception {
        JsonNode tv = code();
        String key = tv.get("deviceKey").asText();
        long id = pairing.rows().get(0).getId();

        assertEquals(Set.of("/api/calls/displays/pass", "/api/calls/displays/feed"), pairing.keyRoute.paths());
        assertEquals("ROLE_CALL_DISPLAY", pairing.keyRoute.role());
        assertEquals("UNPAIRED", pairing.keyRoute.refusedReason());
        assertEquals(Optional.of("display:" + id), pairing.keyRoute.principalFor(key));
        assertEquals(Optional.empty(), pairing.keyRoute.principalFor(key.substring(1) + "A"));
        assertEquals(Optional.empty(), pairing.keyRoute.principalFor("not a key"));
        assertEquals(Optional.empty(), pairing.keyRoute.disabledReason());
        store.scheduler.advance(Duration.ofMinutes(10));
        assertEquals(Optional.empty(), pairing.keyRoute.principalFor(key), "a code nobody typed runs out with its key");
    }

    @Test
    void aWrongKeyIsUnpaired() throws Exception {
        pass("A".repeat(43), false).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.reason").value("UNPAIRED"));
        mvc.perform(page(post("/api/calls/displays/pass"))).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.reason").value("UNPAIRED"));
        assertFalse(pairing.rows().stream().anyMatch(row -> row.getClaimedAt() != null));
    }
}
