package com.open.spring.mvc.calls.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.InputStream;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.video.InCallTestCall;
import com.open.spring.mvc.person.Person;

/**
 * Our site on the TV: PUT /api/calls/{id}/site {url} for moderators, the presenter on stage and (when the school
 * allows it) students; the shared fixture's host rules; the remote for the one who started it or a moderator;
 * the room's state and only that room's TV feed; cleared by Stop and by the call's end. Galène and the mesh.
 */
class CallSiteHttpTest {

    private final ObjectMapper json = new ObjectMapper();
    private InCallTestCall call;
    private CallSiteSettings settings;
    private CallSites sites;
    private final Set<String> onStage = new HashSet<>();

    private void setUp(InCallTestCall testCall) {
        call = testCall;
        settings = new CallSiteSettings();
        settings.setExtraHosts("localhost:4600, demo.school.example");
        sites = new CallSites(call.seats, call.store.directory, (room, identity) -> onStage.contains(identity), settings);
        call.store.with(new CallSiteSections(sites));
        call.serve(new CallSiteController(call.calls(), sites));
        call.joins(call.teacher);
        call.joins(call.mentor);
        call.joins(call.ada);
        call.joins(call.niko);
    }

    private ResultActions show(Person person, String body) throws Exception {
        return call.send(put("/api/calls/" + call.id() + "/site").content(body), person);
    }

    private ResultActions showUrl(Person person, String url) throws Exception {
        return show(person, "{\"url\":" + json.writeValueAsString(url) + "}");
    }

    @Test
    void aTeacherShowsTheTeamsSiteAndTheRoomAndItsTvGetItByRole() throws Exception {
        for (InCallTestCall testCall : new InCallTestCall[] {InCallTestCall.galene(), InCallTestCall.mesh()}) {
            setUp(testCall);
            showUrl(call.teacher, "https://nova.github.io/").andExpect(status().isOk())
                    .andExpect(jsonPath("$.url").value("https://nova.github.io/"))
                    .andExpect(jsonPath("$.host").value("nova.github.io"))
                    .andExpect(jsonPath("$.startedBy").value("teacher"))
                    .andExpect(jsonPath("$.seq").value(1))
                    .andExpect(jsonPath("$.loadSeconds").value(8));
            @SuppressWarnings("unchecked")
            Map<String, Object> state = new ObjectMapper().convertValue(call.store.directory.current(call.roomName()).get("site"), Map.class);
            assertEquals("https://nova.github.io/", state.get("url"));
            Map<String, Object> tv = sites.forTv(call.roomName()).orElseThrow();
            assertEquals("teacher", tv.get("startedBy"));
            assertFalse(json.writeValueAsString(tv).contains(InCallTestCall.identity(call.teacher)), "no identity on the TV");
            assertTrue(sites.forTv("another-room").isEmpty(), "only this room's TV frames it");
        }
    }

    @Test
    void whoMayStartIt() throws Exception {
        setUp(InCallTestCall.galene());
        showUrl(call.ada, "https://nova.github.io/").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_ALLOWED"));
        showUrl(call.mentor, "https://nova.github.io/").andExpect(status().isForbidden());
        onStage.add(InCallTestCall.identity(call.mentor));
        showUrl(call.mentor, "https://nova.github.io/").andExpect(status().isOk()).andExpect(jsonPath("$.startedBy").value("mentor"));
        call.send(delete("/api/calls/" + call.id() + "/site"), call.mentor).andExpect(status().isNoContent());
        settings.setStudents(true);
        showUrl(call.ada, "https://nova.github.io/").andExpect(status().isOk()).andExpect(jsonPath("$.startedBy").value("student"));
        showUrl(call.stranger, "https://nova.github.io/").andExpect(status().isForbidden());
    }

    @Test
    void theHostRulesAreTheSharedFixtures() throws Exception {
        setUp(InCallTestCall.galene());
        JsonNode fixture;
        try (InputStream in = getClass().getResourceAsStream("/calls/site-urls.json")) {
            fixture = json.readTree(in);
        }
        for (JsonNode row : fixture.get("allowed")) {
            showUrl(call.teacher, row.get("link").asText()).andExpect(status().isOk())
                    .andExpect(jsonPath("$.url").value(row.get("url").asText()))
                    .andExpect(jsonPath("$.host").value(row.get("host").asText()));
        }
        for (JsonNode row : fixture.get("refused")) {
            showUrl(call.teacher, row.asText()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("SITE_NOT_ALLOWED"));
        }
    }

    @Test
    void theRemoteReloadsGoesBackAndStaysOnTheSameHost() throws Exception {
        setUp(InCallTestCall.mesh());
        settings.setStudents(true);
        showUrl(call.ada, "https://nova.github.io/planner/").andExpect(status().isOk());
        show(call.ada, "{\"path\":\"/planner/week?d=3\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("https://nova.github.io/planner/week?d=3")).andExpect(jsonPath("$.seq").value(2));
        show(call.ada, "{\"path\":\"//evil.example/\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.host").value("nova.github.io"));
        show(call.ada, "{\"path\":\"@evil.example/\"}").andExpect(status().isBadRequest());
        show(call.ada, "{\"action\":\"reload\"}").andExpect(status().isOk()).andExpect(jsonPath("$.seq").value(4));
        show(call.ada, "{\"action\":\"home\"}").andExpect(status().isOk()).andExpect(jsonPath("$.url").value("https://nova.github.io/planner/"));
        show(call.niko, "{\"action\":\"reload\"}").andExpect(status().isForbidden());
        showUrl(call.niko, "https://ocs-demo.github.io/").andExpect(status().isForbidden());
        show(call.teacher, "{\"action\":\"reload\"}").andExpect(status().isOk());
        call.send(delete("/api/calls/" + call.id() + "/site"), call.niko).andExpect(status().isForbidden());
        call.send(delete("/api/calls/" + call.id() + "/site"), call.ada).andExpect(status().isNoContent());
        assertTrue(sites.forTv(call.roomName()).isEmpty());
        assertFalse(call.store.directory.current(call.roomName()).containsKey("site"));
    }

    @Test
    void theCallsEndClearsItAndOffMeansOff() throws Exception {
        setUp(InCallTestCall.galene());
        showUrl(call.teacher, "http://localhost:4600/").andExpect(status().isOk());
        sites.ended(new CallEnded(call.room, Instant.EPOCH, Instant.EPOCH.plusSeconds(60), List.of()));
        assertTrue(sites.forTv(call.roomName()).isEmpty());
        settings.setEnabled(false);
        showUrl(call.teacher, "https://nova.github.io/").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("SITE_OFF"));
    }
}
