package com.open.spring.mvc.calls.broadcast;

import static com.open.spring.mvc.calls.broadcast.BroadcastTestStore.page;
import static com.open.spring.mvc.calls.broadcast.BroadcastTestStore.read;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.broadcast.BroadcastTestStore.Tv;
import com.open.spring.mvc.person.Person;

/**
 * The student TV station: students in a group with a room propose a segment, and nothing reaches a TV
 * until a teacher approves it (with releases on file when a screen is in it). A screen's channels say
 * whether it takes the school's segments and which classes' segments it takes.
 */
class CallBroadcastStationTest {

    private BroadcastTestStore store;
    private Person teacher;
    private Person ada;
    private Person bob;
    private Tv csaTv;
    private Tv cspTv;

    @BeforeEach
    void setUp() throws Exception {
        store = new BroadcastTestStore(new CallTestStore());
        teacher = store.calls.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        ada = store.calls.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        bob = store.calls.person(2, "bob", "ROLE_USER", "ROLE_STUDENT");
        store.calls.group(12, "Jarvis3000", ada, teacher);
        store.calls.group(30, "CSA", ada, bob, teacher);
        store.calls.group(31, "CSP", bob, teacher);
        csaTv = store.pairTv(teacher, "COURSE", "CSA", "Room 101");
        cspTv = store.pairTv(teacher, "COURSE", "CSP", "Room 102");
    }

    private ResultActions ask(Person person, String body) throws Exception {
        return store.mvc.perform(page(post("/api/calls/broadcasts/requests")).principal(CallTestStore.login(person))
                .content(body));
    }

    private static String cardFor(long group, String screens) {
        return "{\"groupId\":" + group + ",\"kind\":\"CARD\",\"title\":\"Robotics demo\",\"card\":{\"title\":\"Robotics demo\","
                + "\"body\":\"Lunch in room 210\"},\"minutes\":5,\"screens\":\"" + screens + "\"}";
    }

    private ResultActions approve(Person person, String id, String body) throws Exception {
        return store.mvc.perform(page(post("/api/calls/broadcasts/requests/" + id + "/approve"))
                .principal(CallTestStore.login(person)).content(body));
    }

    private JsonNode broadcastOn(Tv tv) throws Exception {
        JsonNode live = read(store.feed(tv, false).andExpect(status().isOk())).path("sections").path("broadcast").path("live");
        return live.isArray() && live.size() > 0 ? live.get(0) : null;
    }

    @Test
    void theStationIsOffUntilTheSchoolTurnsItOn() throws Exception {
        store.settings.setStationEnabled(false);
        ask(ada, cardFor(12, "COURSE")).andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("BROADCASTS_OFF"));
    }

    @Test
    void aStudentsRequestWaitsForATeacherAndReachesNoTv() throws Exception {
        JsonNode asked = read(ask(ada, cardFor(12, "COURSE")).andExpect(status().isOk())).get("request");
        assertEquals("WAITING", asked.get("state").asText());
        assertEquals("Jarvis3000", asked.get("group").asText());
        store.calls.scheduler.clock.advance(Duration.ofSeconds(10));
        assertNull(broadcastOn(csaTv));
        JsonNode mine = read(store.mvc.perform(page(get("/api/calls/broadcasts/requests/mine"))
                .principal(CallTestStore.login(ada))).andExpect(status().isOk()));
        assertEquals(asked.get("id").asText(), mine.get("requests").get(0).get("id").asText());
        JsonNode waiting = read(store.mvc.perform(page(get("/api/calls/broadcasts/requests"))
                .principal(CallTestStore.login(teacher))).andExpect(status().isOk()));
        assertEquals(1, waiting.get("requests").size());
        assertEquals("ada", waiting.get("requests").get(0).get("requester").asText());
    }

    @Test
    void onlyTheGroupsMembersAskForIt() throws Exception {
        ask(bob, cardFor(12, "COURSE")).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_ALLOWED"));
    }

    @Test
    void studentsNeitherSeeTheQueueNorApprove() throws Exception {
        String id = read(ask(ada, cardFor(12, "COURSE")).andExpect(status().isOk())).get("request").get("id").asText();
        approve(ada, id, "{}").andExpect(status().isForbidden());
        store.mvc.perform(page(get("/api/calls/broadcasts/requests")).principal(CallTestStore.login(bob)))
                .andExpect(status().isForbidden());
    }

    @Test
    void anApprovedClassSegmentGoesToThatClasssTvsUnderTheStudentBand() throws Exception {
        String id = read(ask(ada, cardFor(12, "COURSE")).andExpect(status().isOk())).get("request").get("id").asText();
        JsonNode approved = read(approve(teacher, id, "{}").andExpect(status().isOk()));
        assertEquals("APPROVED", approved.get("request").get("state").asText());
        JsonNode broadcast = approved.get("broadcast");
        assertEquals("STUDENT", broadcast.get("band").asText());
        assertEquals(1, broadcast.get("screens").size()); // ada's classes: CSA only
        store.calls.scheduler.clock.advance(Duration.ofSeconds(5));
        JsonNode onTv = broadcastOn(csaTv);
        assertNotNull(onTv);
        assertEquals("STUDENT", onTv.get("band").asText());
        assertFalse(onTv.toString().contains("ada"));
        assertNull(broadcastOn(cspTv));
        store.calls.scheduler.clock.advance(Duration.ofMinutes(4));
        assertEquals("LIVE", read(store.mvc.perform(page(get("/api/calls/broadcasts/requests/mine"))
                .principal(CallTestStore.login(ada)))).get("requests").get(0).get("state").asText());
        store.calls.scheduler.clock.advance(Duration.ofSeconds(62));
        assertEquals("ENDED", read(store.mvc.perform(page(get("/api/calls/broadcasts/requests/mine"))
                .principal(CallTestStore.login(ada)))).get("requests").get(0).get("state").asText());
    }

    @Test
    void aScreenSegmentNeedsReleasesOnFileAndItsStudentPresents() throws Exception {
        String id = read(ask(ada, "{\"groupId\":12,\"kind\":\"SCREEN\",\"title\":\"Our game\",\"minutes\":3,\"screens\":\"SCHOOL\"}")
                .andExpect(status().isOk())).get("request").get("id").asText();
        approve(teacher, id, "{}").andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("RELEASES_REQUIRED"));
        JsonNode approved = read(approve(teacher, id, "{\"releasesOnFile\":true}").andExpect(status().isOk()));
        assertEquals(2, approved.get("broadcast").get("screens").size());
        JsonNode pass = read(store.mvc.perform(page(post("/api/calls/broadcasts/requests/" + id + "/pass"))
                .principal(CallTestStore.login(ada))).andExpect(status().isOk()));
        assertTrue(pass.get("group").asText().startsWith("ocs/tv-"));
        store.mvc.perform(page(post("/api/calls/broadcasts/requests/" + id + "/pass")).principal(CallTestStore.login(bob)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_YOURS"));
    }

    @Test
    void theRequesterCancelsAndATeacherDeclines() throws Exception {
        String first = read(ask(ada, cardFor(12, "COURSE")).andExpect(status().isOk())).get("request").get("id").asText();
        assertEquals("CANCELLED", read(store.mvc.perform(page(post("/api/calls/broadcasts/requests/" + first + "/cancel"))
                .principal(CallTestStore.login(ada))).andExpect(status().isOk())).get("request").get("state").asText());
        String second = read(ask(ada, cardFor(12, "COURSE")).andExpect(status().isOk())).get("request").get("id").asText();
        assertEquals("DECLINED", read(store.mvc.perform(page(post("/api/calls/broadcasts/requests/" + second + "/cancel"))
                .principal(CallTestStore.login(teacher))).andExpect(status().isOk())).get("request").get("state").asText());
        store.mvc.perform(page(post("/api/calls/broadcasts/requests/" + second + "/cancel")).principal(CallTestStore.login(bob)))
                .andExpect(status().isForbidden());
    }

    @Test
    void aScreenThatLeftTheSchoolChannelSkipsSchoolSegments() throws Exception {
        store.mvc.perform(page(put("/api/calls/displays/" + cspTv.id() + "/channels")).principal(CallTestStore.login(teacher))
                .content("{\"school\":false,\"courses\":[]}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.school").value(false));
        String id = read(ask(ada, cardFor(12, "SCHOOL")).andExpect(status().isOk())).get("request").get("id").asText();
        JsonNode approved = read(approve(teacher, id, "{}").andExpect(status().isOk()));
        assertEquals(1, approved.get("broadcast").get("screens").size());
        assertEquals(csaTv.id(), approved.get("broadcast").get("screens").get(0).get("id").asLong());
    }

    @Test
    void aScreenCanTakeAnotherClasssSegments() throws Exception {
        store.mvc.perform(page(put("/api/calls/displays/" + cspTv.id() + "/channels")).principal(CallTestStore.login(teacher))
                .content("{\"school\":true,\"courses\":[\"csa\"]}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.courses[0]").value("CSA"));
        String id = read(ask(ada, cardFor(12, "COURSE")).andExpect(status().isOk())).get("request").get("id").asText();
        assertEquals(2, read(approve(teacher, id, "{}").andExpect(status().isOk())).get("broadcast").get("screens").size());
    }

    @Test
    void studentsDontChangeAScreensChannels() throws Exception {
        store.mvc.perform(page(put("/api/calls/displays/" + cspTv.id() + "/channels")).principal(CallTestStore.login(ada))
                .content("{\"school\":false,\"courses\":[]}")).andExpect(status().isForbidden());
    }

    @Test
    void aSegmentRunsAtMostTheStationsMinutes() throws Exception {
        ask(ada, "{\"groupId\":12,\"kind\":\"CARD\",\"title\":\"Long\",\"card\":{\"title\":\"Long\",\"body\":\"x\"},"
                + "\"minutes\":11,\"screens\":\"COURSE\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("BAD_BROADCAST"));
    }

    @Test
    void aNewRequestReplacesTheOneStillWaiting() throws Exception {
        String first = read(ask(ada, cardFor(12, "COURSE")).andExpect(status().isOk())).get("request").get("id").asText();
        ask(ada, cardFor(12, "SCHOOL")).andExpect(status().isOk());
        JsonNode mine = read(store.mvc.perform(page(get("/api/calls/broadcasts/requests/mine"))
                .principal(CallTestStore.login(ada))));
        assertEquals(2, mine.get("requests").size());
        for (JsonNode request : mine.get("requests")) {
            if (request.get("id").asText().equals(first)) {
                assertEquals("CANCELLED", request.get("state").asText());
            }
        }
    }
}
