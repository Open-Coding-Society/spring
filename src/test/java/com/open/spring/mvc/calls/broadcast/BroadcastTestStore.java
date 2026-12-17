package com.open.spring.mvc.calls.broadcast;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.pairing.PairingTestStore;
import com.open.spring.mvc.person.Person;

/**
 * Broadcasts over a PairingTestStore, wired as Spring wires them: broadcasts and the station switched
 * on, the feed section in the kit, and MockMvc over the broadcast controller and the TVs' display
 * controller together, so a test can start a broadcast and read it back from a paired TV's feed.
 */
final class BroadcastTestStore {

    static final String ORIGIN = "http://localhost:4500";
    static final ObjectMapper JSON = new ObjectMapper();

    final CallTestStore calls;
    final PairingTestStore pairing;
    final CallBroadcastSettings settings = new CallBroadcastSettings();
    final CallBroadcastChannels channels = new CallBroadcastChannels();
    final CallBroadcastScreens screens;
    final CallBroadcastService service;
    final CallBroadcastRequests requests;
    final CallBroadcastFeedSection section;
    final MockMvc mvc;

    BroadcastTestStore(CallTestStore calls) {
        this.calls = calls;
        this.pairing = new PairingTestStore(calls);
        settings.setEnabled(true);
        settings.setStationEnabled(true);
        Clock clock = calls.scheduler.clock;
        screens = new CallBroadcastScreens(pairing.table, pairing.claims, pairing.screens, channels, calls.properties);
        service = new CallBroadcastService(settings, calls.properties, screens, pairing.beats, calls.transport(),
                calls.services, clock);
        requests = new CallBroadcastRequests(settings, service, screens, calls.groups, calls.courses, clock);
        section = new CallBroadcastFeedSection(settings, service);
        calls.with(section);
        mvc = MockMvcBuilders.standaloneSetup(
                new CallBroadcastApiRestController(calls.controller(), service, requests),
                pairing.controller())
                .setControllerAdvice(calls.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json()
                        .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build()))
                .build();
    }

    static MockHttpServletRequestBuilder page(MockHttpServletRequestBuilder request) {
        return request.header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON);
    }

    static JsonNode read(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        return body.isEmpty() ? JSON.nullNode() : JSON.readTree(body);
    }

    /** Pairs a new TV with a room as this teacher, by its code; returns {key, id}. */
    Tv pairTv(Person teacher, String contextType, String contextKey, String name) throws Exception {
        JsonNode code = read(mvc.perform(page(post("/api/calls/displays/codes"))).andExpect(status().isOk()));
        JsonNode screen = read(mvc.perform(page(post("/api/calls/displays/claim")).principal(CallTestStore.login(teacher))
                .content("{\"code\":\"" + code.get("code").asText() + "\",\"contextType\":\"" + contextType
                        + "\",\"contextKey\":\"" + contextKey + "\",\"name\":\"" + name + "\"}"))
                .andExpect(status().isOk()));
        return new Tv(code.get("deviceKey").asText(), screen.get("id").asLong());
    }

    /** A paired TV's poll for its feed, reporting whether its sound is blocked. */
    ResultActions feed(Tv tv, boolean soundBlocked) throws Exception {
        return mvc.perform(page(post("/api/calls/displays/feed")).header(HttpHeaders.AUTHORIZATION, "Bearer " + tv.key())
                .content("{\"status\":\"idle\",\"soundBlocked\":" + soundBlocked + ",\"version\":\"1.4.0\"}"));
    }

    record Tv(String key, long id) {}
}
