package com.open.spring.mvc.calls.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/**
 * GET /api/calls/settings (signed in) and GET /api/calls/settings/public (signed out): what a call page
 * or a TV may know about how calls are set up, and never a secret.
 */
class CallSettingsHttpTest {

    private static final String ORIGIN = "http://localhost:4500";
    private static final String CAPTION_BOT_KEY = "caption-bot-secret-0123456789";
    private static final String INGEST_KEY = "ingest-secret-0123456789";
    private static final String TURN_CREDENTIAL = "turn-secret-0123456789";

    private final ObjectMapper json = Jackson2ObjectMapperBuilder.json().build();
    private CallTestStore store;
    private MockMvc mvc;

    private static CallFeatureSetting setting(String key, Object value) {
        return new CallFeatureSetting() {
            @Override
            public String key() {
                return key;
            }

            @Override
            public Object value() {
                return value;
            }
        };
    }

    private void calls(CallTestStore withStore) {
        store = withStore;
        store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        store.properties.getMesh().setIceUrls(List.of("turn:turn.example.test:3478"));
        store.properties.getMesh().setTurnUsername("ocs");
        store.properties.getMesh().setTurnCredential(TURN_CREDENTIAL);
        store.with(setting("captions.enabled", true))
                .with(setting("captions.max-lines", 3))
                .with(setting("captions.bot-key", CAPTION_BOT_KEY))
                .with(setting("broadcast.ingest-key", INGEST_KEY))
                .with(setting("display.max-shown", 99));
        CallApiRestController calls = store.controller();
        mvc = MockMvcBuilders.standaloneSetup(calls, store.settingsController(calls))
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .build();
    }

    private static MockHttpServletRequestBuilder fromPages(MockHttpServletRequestBuilder request) {
        return request.header("Origin", ORIGIN).header("X-Origin", "client");
    }

    private ResultActions signedIn(String path) throws Exception {
        return mvc.perform(fromPages(get(path)).principal(CallTestStore.login(store.people.findByUid("ada"))));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @Test
    void aSignedInPageReadsTheMediaThePollAndEveryFeature() throws Exception {
        calls(new CallTestStore());

        JsonNode settings = body(signedIn("/api/calls/settings"));

        assertEquals("galene", settings.get("media").asText());
        assertTrue(settings.get("mediaConfigured").asBoolean());
        assertEquals(5, settings.get("feed").get("minPollSeconds").asInt());
        JsonNode features = settings.get("features");
        assertEquals(false, features.get("display.pairing-enabled").asBoolean());
        assertEquals(4, features.get("display.max-shown").asInt(), "a feature can't change a built-in setting");
        assertEquals(12, features.get("display.claim-hours").asInt());
        assertEquals(4, features.get("relay.pointer-per-second").asInt());
        assertEquals(1, features.get("relay.code-per-second").asInt());
        assertEquals(2, features.get("relay.hand-per-second").asInt());
        assertEquals(true, features.get("captions.enabled").asBoolean());
        assertEquals(3, features.get("captions.max-lines").asInt());
    }

    @Test
    void aSignedOutPageReadsOnlyTheMediaAndTheSwitches() throws Exception {
        calls(CallTestStore.mesh());
        store.properties.getDisplay().setPairingEnabled(true);

        JsonNode settings = body(mvc.perform(fromPages(get("/api/calls/settings/public"))));

        assertEquals("mesh", settings.get("media").asText());
        assertEquals(List.of("media", "features"), iterable(settings.fieldNames()));
        settings.get("features").fields().forEachRemaining(entry ->
                assertTrue(entry.getValue().isBoolean(), entry.getKey() + " is a switch"));
        assertEquals(true, settings.get("features").get("display.pairing-enabled").asBoolean());
        assertEquals(true, settings.get("features").get("captions.enabled").asBoolean());
        assertFalse(settings.get("features").has("display.max-shown"));
    }

    @Test
    void neitherAnswerEverHoldsASecret() throws Exception {
        calls(new CallTestStore());

        for (String answer : List.of(
                signedIn("/api/calls/settings").andReturn().getResponse().getContentAsString(),
                mvc.perform(fromPages(get("/api/calls/settings/public"))).andReturn().getResponse().getContentAsString())) {
            assertFalse(answer.contains(CAPTION_BOT_KEY));
            assertFalse(answer.contains(INGEST_KEY));
            assertFalse(answer.contains(TURN_CREDENTIAL));
            assertFalse(answer.contains(CallTestStore.GALENE_KEY));
            assertFalse(answer.contains("bot-key"), "a setting whose value isn't a switch or a number is left out");
        }
    }

    @Test
    void theMemberAnswerNeedsASignInAndBothNeedCallsOnAndAPage() throws Exception {
        calls(new CallTestStore());

        mvc.perform(fromPages(get("/api/calls/settings"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/calls/settings/public")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("origin_rejected"));
        store.properties.setEnabled(false);
        mvc.perform(fromPages(get("/api/calls/settings/public"))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("calls_disabled"));
        signedIn("/api/calls/settings").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("calls_disabled"));
    }

    private static List<String> iterable(java.util.Iterator<String> names) {
        List<String> out = new java.util.ArrayList<>();
        names.forEachRemaining(out::add);
        return out;
    }
}
