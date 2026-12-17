package com.open.spring.mvc.calls.captions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.security.CallKeys;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.calls.video.InCallTestCall;

/**
 * Captions: a moderator turns them on for a call (POST /api/calls/{id}/captions), every page sees the
 * envelope's captions key, and the caption bot, with its own key in X-Caption-Bot-Key, lists the rooms
 * that want captions and gets a pass that may only send captions. Off and test-only by default.
 */
class CallCaptionsHttpTest {

    private static final String BOT_KEY = "bot-key-for-tests-only";
    private final ObjectMapper json = new ObjectMapper();

    private InCallTestCall call;
    private CallCaptionsSettings settings;
    private CallCaptionsService captions;
    private CallCaptionsSection section;
    private CallCaptionsKeyRoute keyRoute;
    private CallCaptionsFeedSection feed;

    private void setUp(InCallTestCall testCall) {
        call = testCall;
        settings = new CallCaptionsSettings();
        settings.setEnabled(true);
        settings.setBotKey(BOT_KEY);
        captions = new CallCaptionsService(call.seats, call.store.directory, call.store.services, call.store.rules,
                call.store.transport(), call.store.rooms, call.store.properties, settings);
        section = new CallCaptionsSection(captions);
        call.store.with(section);
        call.store.with(new CallCaptionsChannel(captions, call.store.tokens));
        feed = new CallCaptionsFeedSection(captions);
        keyRoute = new CallCaptionsKeyRoute(settings);
        var calls = call.calls();
        call.serve(new CallCaptionsApiRestController(calls, captions, keyRoute),
                new com.open.spring.mvc.calls.relay.CallRelayRestController(calls, call.store.relay));
    }

    private ResultActions turn(boolean on, String language) throws Exception {
        return call.send(post("/api/calls/" + call.id() + "/captions")
                .content("{\"on\":" + on + (language == null ? "" : ",\"language\":\"" + language + "\"") + "}"), call.teacher);
    }

    private ResultActions bot(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String key)
            throws Exception {
        return call.send(key == null ? request : request.header(CallCaptionsKeyRoute.HEADER, key), call.teacher);
    }

    @Test
    void aModeratorTurnsCaptionsOnAndEveryPageSeesIt() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);

        turn(true, "en").andExpect(status().isOk()).andExpect(jsonPath("$.on").value(true))
                .andExpect(jsonPath("$.language").value("en"));
        assertEquals(Map.of("on", true, "language", "en", "tv", false), section.stateFor(call.room).orElseThrow());
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<Map<String, Object>> envelope = org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(call.store.galene, org.mockito.Mockito.atLeastOnce()).publish(eq(call.roomName()), envelope.capture());
        assertEquals(Map.of("on", true, "language", "en", "tv", false), envelope.getValue().get("captions"));

        turn(false, null).andExpect(status().isOk()).andExpect(jsonPath("$.on").value(false));
        assertTrue(section.stateFor(call.room).isEmpty());
    }

    @Test
    void theLobbyReadsWhetherCaptionsAreOnBeforeJoin() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);
        call.get("/api/calls/" + call.id() + "/captions", call.ada).andExpect(status().isOk())
                .andExpect(jsonPath("$.on").value(false));
        turn(true, "en").andExpect(status().isOk());
        call.get("/api/calls/" + call.id() + "/captions", call.ada).andExpect(status().isOk())
                .andExpect(jsonPath("$.on").value(true)).andExpect(jsonPath("$.language").value("en"));
        call.get("/api/calls/" + call.id() + "/captions", call.stranger).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_MEMBER"));
        settings.setEnabled(false);
        call.get("/api/calls/" + call.id() + "/captions", call.ada).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("CAPTIONS_OFF"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void captionsGoToTheTvOnlyWhenAModeratorTicksItAndOnlyFromTheirPage() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);
        call.joins(call.ada);
        String relay = "/api/calls/relay";
        String line = "{\"callId\":" + call.id() + ",\"channel\":\"captions\",\"payload\":{\"text\":\"so the loop stops\"}}";

        turn(true, "en").andExpect(status().isOk());
        assertTrue(feed.feedFor(call.room, call.store.scheduler.clock.instant(), true).isEmpty(), "not on the TV until ticked");
        call.send(post(relay).content(line), call.teacher).andExpect(status().isForbidden());

        call.send(post("/api/calls/" + call.id() + "/captions").content("{\"on\":true,\"language\":\"en\",\"tv\":true}"),
                call.teacher).andExpect(status().isOk()).andExpect(jsonPath("$.tv").value(true));
        Map<String, Object> state = (Map<String, Object>) section.stateFor(call.room).orElseThrow();
        assertEquals(true, state.get("tv"));
        assertEquals(InCallTestCall.identity(call.teacher), state.get("tvSender"));
        assertEquals(Map.of("on", true, "language", "en"), feed.feedFor(call.room, call.store.scheduler.clock.instant(), false).orElseThrow());
        assertEquals("captions", feed.name());

        call.send(post(relay).content(line), call.ada).andExpect(status().isForbidden());
        call.send(post(relay).content(line), call.teacher).andExpect(status().isNoContent());
        org.mockito.ArgumentCaptor<Map<String, Object>> message = org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(call.store.galene).relay(eq(call.roomName()), message.capture(), org.mockito.ArgumentMatchers.isNull(), eq(true));
        assertEquals("so the loop stops", ((JsonNode) message.getValue().get("data")).get("text").asText());
        call.store.scheduler.advance(java.time.Duration.ofSeconds(1));
        call.send(post(relay).content("{\"callId\":" + call.id() + ",\"channel\":\"captions\",\"payload\":{\"text\":\""
                + "x".repeat(301) + "\"}}"), call.teacher).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("invalid_body"));
    }

    @Test
    void onlyAModeratorInTheCallTurnsThemOn() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.ada);
        call.send(post("/api/calls/" + call.id() + "/captions").content("{\"on\":true}"), call.ada)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        turn(true, "en").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_IN_CALL"));
        call.send(post("/api/calls/" + call.id() + "/captions").content("{\"on\":true}"), call.stranger)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MEMBER"));
    }

    @Test
    void theRefusalsHaveTheirReasons() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);
        turn(true, "fr").andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("LANGUAGE_NOT_OFFERED"));
        call.send(post("/api/calls/" + call.id() + "/captions").content("{}"), call.teacher)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("invalid_body"));
        settings.setEnabled(false);
        turn(true, "en").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("CAPTIONS_OFF"));
    }

    @Test
    void theMeshHasNoCaptions() throws Exception {
        setUp(InCallTestCall.mesh());
        call.joins(call.teacher);
        turn(true, "en").andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("CAPTIONS_NEED_GALENE"));
    }

    @Test
    void theBotListsRoomsThatWantCaptionsWhileATeacherIsIn() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);
        bot(get("/api/calls/captions/rooms"), BOT_KEY).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        turn(true, "en").andExpect(status().isOk());

        bot(get("/api/calls/captions/rooms"), BOT_KEY).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].callId").value(call.id()))
                .andExpect(jsonPath("$[0].language").value("en"));
        call.store.connections.left(call.roomName(), "c-teacher", InCallTestCall.identity(call.teacher));
        bot(get("/api/calls/captions/rooms"), BOT_KEY).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void theBotsPassMaySendCaptionsAndNothingElse() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);
        bot(post("/api/calls/captions/pass").content("{\"callId\":" + call.id() + "}"), BOT_KEY)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("CAPTIONS_NOT_ON"));
        turn(true, "en").andExpect(status().isOk());

        String body = bot(post("/api/calls/captions/pass").content("{\"callId\":" + call.id() + "}"), BOT_KEY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.group").value(call.store.properties.getGalene().groupOf(call.roomName())))
                .andExpect(jsonPath("$.canModerate").value(false))
                .andReturn().getResponse().getContentAsString();
        String token = json.readTree(body).get("token").asText();
        JsonNode claims = json.readTree(new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8));
        assertEquals(List.of("caption"), json.convertValue(claims.get("permissions"), List.class));
        String identity = claims.get("sub").asText();
        assertTrue(call.store.services.isService(identity), "the bot is a service: it leaves with the last supervisor");
        assertEquals("caption-bot", call.store.presence.serviceOf(identity).kind());

        turn(false, null).andExpect(status().isOk());
        assertFalse(call.store.services.isService(identity), "turning captions off sends the bot's pass away");
        verify(call.store.galene).kick(eq(call.roomName()), eq(identity), eq("CAPTIONS_OFF"));
    }

    @Test
    void theBotsKeyIsCheckedAndABlankKeyMeansNoBot() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);
        bot(get("/api/calls/captions/rooms"), "wrong").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.reason").value("KEY_NOT_VALID"));
        bot(get("/api/calls/captions/rooms"), null).andExpect(status().isUnauthorized());

        assertEquals(CallRoles.CAPTIONS, keyRoute.role());
        assertEquals("X-Caption-Bot-Key", keyRoute.header());
        assertEquals(java.util.Set.of("/api/calls/captions/rooms", "/api/calls/captions/pass"), keyRoute.paths());
        assertEquals("caption-bot", keyRoute.principalFor(BOT_KEY).orElseThrow());
        assertTrue(keyRoute.principalFor("wrong").isEmpty());
        assertTrue(keyRoute.disabledReason().isEmpty());

        settings.setBotKey("");
        assertEquals("CAPTIONS_OFF", keyRoute.disabledReason().orElseThrow());
        assertTrue(keyRoute.principalFor("").isEmpty());
        bot(get("/api/calls/captions/rooms"), BOT_KEY).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("CAPTIONS_OFF"));
        assertEquals(CallKeys.hash(BOT_KEY).length(), 64);
    }

    @Test
    void captionsEndWithTheCall() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);
        turn(true, "en").andExpect(status().isOk());
        captions.ended(new com.open.spring.mvc.calls.lifecycle.CallEnded(call.room, java.time.Instant.EPOCH,
                call.store.scheduler.clock.instant(), List.of()));
        assertTrue(section.stateFor(call.room).isEmpty());
    }
}
