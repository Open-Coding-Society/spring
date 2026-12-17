package com.open.spring.mvc.capstone.andon;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.open.spring.mvc.calls.CallTestStore;

/**
 * The team pulse over HTTP, on Galène and on the mesh: a team member who is a student (or staff) sets the light,
 * mentors and the rest of the team read it, only staff read the reason, acknowledge and list the history, and a
 * light set on an earlier school day is off.
 */
class AndonHttpTest {

    private CapstoneTestTeams school;
    private MockMvc mvc;
    private AndonProperties settings;

    static Stream<CallTestStore> transports() {
        return Stream.of(new CallTestStore(), CallTestStore.mesh());
    }

    private void open(CallTestStore store) {
        school = new CapstoneTestTeams(store);
        settings = new AndonProperties();
        new AndonTableInitializer(school.jdbc, store.properties).initialize();
        AndonService andon = new AndonService(new AndonRepository(school.jdbc), school.teams, settings, store.properties,
                store.scheduler.clock);
        mvc = school.mvc(new AndonApiRestController(store.controller(), andon));
    }

    @AfterEach
    void close() {
        school.close();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String uid) throws Exception {
        return CapstoneTestTeams.send(mvc, school, request, uid);
    }

    private ResultActions light(String uid, long groupId, String body) throws Exception {
        return send(put("/api/andon/" + groupId).contentType(MediaType.APPLICATION_JSON).content(body), uid);
    }

    private ResultActions acknowledge(String uid, long groupId) throws Exception {
        return send(post("/api/andon/" + groupId + "/acknowledge").contentType(MediaType.APPLICATION_JSON), uid);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void aStudentOnTheTeamSetsTheLightAndTheTeamSeesItWithoutTheReason(CallTestStore store) throws Exception {
        open(store);

        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"RED\",\"reason\":\"login broken\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.color").value("RED"))
                .andExpect(jsonPath("$.team").value("OCS Comm and Cap"))
                .andExpect(jsonPath("$.reason").doesNotExist());

        send(get("/api/andon").param("group", "12"), "niko")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teams", hasSize(1)))
                .andExpect(jsonPath("$.teams[0].color").value("RED"))
                .andExpect(jsonPath("$.teams[0].canSet").value(true))
                .andExpect(jsonPath("$.teams[0].acknowledged").value(false))
                .andExpect(jsonPath("$.teams[0].reason").doesNotExist())
                .andExpect(jsonPath("$.teams[0].setBy").doesNotExist());
    }

    @ParameterizedTest
    @MethodSource("transports")
    void theTeacherSeesEveryTeamOfTheCourseWithReasonsAndWhoSetThem(CallTestStore store) throws Exception {
        open(store);
        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"RED\",\"reason\":\"login broken\"}").andExpect(status().isOk());
        light("rory", CapstoneTestTeams.JARVIS, "{\"color\":\"GREEN\"}").andExpect(status().isOk());

        send(get("/api/andon").param("course", "csa"), "avery")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.course").value("CSA"))
                .andExpect(jsonPath("$.canAcknowledge").value(true))
                .andExpect(jsonPath("$.teams", hasSize(2)))
                .andExpect(jsonPath("$.teams[0].team").value("Jarvis3000"))
                .andExpect(jsonPath("$.teams[0].color").value("GREEN"))
                .andExpect(jsonPath("$.teams[1].team").value("OCS Comm and Cap"))
                .andExpect(jsonPath("$.teams[1].reason").value("login broken"))
                .andExpect(jsonPath("$.teams[1].setBy").value("ada"));
    }

    @Test
    void aStudentsReadOfTheCourseListsOnlyTheirOwnTeam() throws Exception {
        open(new CallTestStore());

        send(get("/api/andon").param("course", "CSA"), "ada")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canAcknowledge").value(false))
                .andExpect(jsonPath("$.teams", hasSize(1)))
                .andExpect(jsonPath("$.teams[0].team").value("OCS Comm and Cap"))
                .andExpect(jsonPath("$.teams[0].color").value(nullValue()));
    }

    @Test
    void withNoCourseOrGroupEachPersonReadsTheirOwnTeamsAndStaffReadEveryTeam() throws Exception {
        open(new CallTestStore());

        send(get("/api/andon"), "callmentor").andExpect(status().isOk()).andExpect(jsonPath("$.teams", hasSize(2)));
        send(get("/api/andon"), "rory").andExpect(status().isOk()).andExpect(jsonPath("$.teams", hasSize(1)));
        send(get("/api/andon"), "quinn").andExpect(status().isOk()).andExpect(jsonPath("$.teams", hasSize(2)));
        send(get("/api/andon"), "stranger").andExpect(status().isOk()).andExpect(jsonPath("$.teams", hasSize(0)));
    }

    @ParameterizedTest
    @MethodSource("transports")
    void aMentorReadsTheLightButNeverSetsIt(CallTestStore store) throws Exception {
        open(store);

        light("callmentor", CapstoneTestTeams.COMM, "{\"color\":\"GREEN\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ON_TEAM"));
        send(get("/api/andon").param("group", "12"), "callmentor")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teams[0].canSet").value(false));
    }

    @Test
    void someoneOffTheTeamNeitherSetsNorReadsIt() throws Exception {
        open(new CallTestStore());

        light("stranger", CapstoneTestTeams.COMM, "{\"color\":\"GREEN\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ON_TEAM"));
        send(get("/api/andon").param("group", "12"), "stranger")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ON_TEAM"));
    }

    @Test
    void theTeacherMaySetATeamsLight() throws Exception {
        open(new CallTestStore());

        light("avery", CapstoneTestTeams.COMM, "{\"color\":\"YELLOW\",\"reason\":\"checking in\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reason").value("checking in"));
    }

    @Test
    void aGroupThatIsNotACapstoneTeamHasNoLight() throws Exception {
        open(new CallTestStore());

        light("ada", CapstoneTestTeams.NOT_A_TEAM, "{\"color\":\"RED\"}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("TEAM_NOT_FOUND"));
        light("ada", 999, "{\"color\":\"RED\"}").andExpect(status().isNotFound());
        send(get("/api/andon").param("group", "30"), "ada").andExpect(status().isNotFound());
    }

    @Test
    void onlyTheThreeColoursAndAShortReasonAreTaken() throws Exception {
        open(new CallTestStore());

        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"BLUE\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("INVALID_COLOR"));
        light("ada", CapstoneTestTeams.COMM, "{}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("INVALID_COLOR"));
        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"RED\",\"reason\":\"" + "x".repeat(201) + "\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("REASON_TOO_LONG"));
        light("ada", CapstoneTestTeams.COMM, "not json")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("invalid_body"));
    }

    @Test
    void greenKeepsNoReasonAndABlankReasonIsNone() throws Exception {
        open(new CallTestStore());
        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"GREEN\",\"reason\":\"all good\"}").andExpect(status().isOk());
        send(get("/api/andon").param("group", "12"), "avery").andExpect(jsonPath("$.teams[0].reason").value(nullValue()));

        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"YELLOW\",\"reason\":\"   \"}").andExpect(status().isOk());
        send(get("/api/andon").param("group", "12"), "avery").andExpect(jsonPath("$.teams[0].reason").value(nullValue()));
    }

    @ParameterizedTest
    @MethodSource("transports")
    void theTeacherSaysOnMyWayAndTheTeamSeesWho(CallTestStore store) throws Exception {
        open(store);
        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"RED\",\"reason\":\"login broken\"}");

        acknowledge("avery", CapstoneTestTeams.COMM)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledged").value(true))
                .andExpect(jsonPath("$.acknowledgedBy").value("avery"))
                .andExpect(jsonPath("$.reason").value("login broken"));
        send(get("/api/andon").param("group", "12"), "niko")
                .andExpect(jsonPath("$.teams[0].acknowledged").value(true))
                .andExpect(jsonPath("$.teams[0].acknowledgedBy").value("avery"));
        acknowledge("avery", CapstoneTestTeams.COMM).andExpect(status().isOk());
    }

    @Test
    void onlyStaffSayOnMyWay() throws Exception {
        open(new CallTestStore());
        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"RED\"}");

        acknowledge("ada", CapstoneTestTeams.COMM)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_STAFF"));
        acknowledge("callmentor", CapstoneTestTeams.COMM)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_STAFF"));
    }

    @Test
    void aGreenOrUnsetLightHasNothingToAcknowledge() throws Exception {
        open(new CallTestStore());

        acknowledge("avery", CapstoneTestTeams.COMM)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("NOTHING_TO_ACKNOWLEDGE"));
        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"GREEN\"}");
        acknowledge("avery", CapstoneTestTeams.COMM).andExpect(status().isConflict());
    }

    @Test
    void aChangedLightAsksAgainButTheSameLightKeepsTheAnswer() throws Exception {
        open(new CallTestStore());
        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"RED\",\"reason\":\"login broken\"}");
        acknowledge("avery", CapstoneTestTeams.COMM);

        light("niko", CapstoneTestTeams.COMM, "{\"color\":\"RED\",\"reason\":\"login broken\"}")
                .andExpect(jsonPath("$.acknowledged").value(true));
        light("niko", CapstoneTestTeams.COMM, "{\"color\":\"RED\",\"reason\":\"now the build too\"}")
                .andExpect(jsonPath("$.acknowledged").value(false));
        assertEquals(2, school.jdbc.queryForObject("SELECT COUNT(*) FROM capstone_andon", Integer.class));
    }

    @Test
    void aLightSetOnAnEarlierSchoolDayIsOff() throws Exception {
        open(new CallTestStore());
        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"RED\"}");

        school.store.scheduler.clock.advance(Duration.ofDays(1));

        send(get("/api/andon").param("group", "12"), "ada")
                .andExpect(jsonPath("$.teams[0].color").value(nullValue()))
                .andExpect(jsonPath("$.teams[0].setAt").value(nullValue()));
        acknowledge("avery", CapstoneTestTeams.COMM).andExpect(status().isConflict());
    }

    @Test
    void theHistoryListsEveryChangeNewestFirstForStaffOnly() throws Exception {
        open(new CallTestStore());
        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"YELLOW\",\"reason\":\"stuck on the CSS\"}");
        school.store.scheduler.clock.advance(Duration.ofMinutes(5));
        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"RED\",\"reason\":\"login broken\"}");
        school.store.scheduler.clock.advance(Duration.ofMinutes(5));
        light("rory", CapstoneTestTeams.JARVIS, "{\"color\":\"GREEN\"}");

        send(get("/api/andon/history").param("course", "CSA"), "avery")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries", hasSize(3)))
                .andExpect(jsonPath("$.entries[0].team").value("Jarvis3000"))
                .andExpect(jsonPath("$.entries[1].reason").value("login broken"))
                .andExpect(jsonPath("$.entries[2].color").value("YELLOW"))
                .andExpect(jsonPath("$.entries[2].setBy").value("ada"));
        send(get("/api/andon/history").param("from", "2026-11-22T12:06:00Z"), "avery")
                .andExpect(jsonPath("$.entries", hasSize(1)));
        send(get("/api/andon/history").param("from", "2026-11-22"), "avery")
                .andExpect(jsonPath("$.entries", hasSize(3)));
        send(get("/api/andon/history").param("from", "yesterday"), "avery")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("INVALID_FROM"));
        send(get("/api/andon/history"), "ada")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_STAFF"));
    }

    @Test
    void rowsOlderThanTheHistoryDaysGoOnTheNextChange() throws Exception {
        open(new CallTestStore());
        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"RED\"}");

        school.store.scheduler.clock.advance(Duration.ofDays(settings.getHistoryDays() + 1));
        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"GREEN\"}");

        assertEquals(1, school.jdbc.queryForObject("SELECT COUNT(*) FROM capstone_andon", Integer.class));
    }

    @Test
    void theAnswerCarriesTheWallsRefreshAndTheServerTime() throws Exception {
        open(new CallTestStore());
        settings.setWallRefreshSeconds(20);

        send(get("/api/andon"), "avery")
                .andExpect(jsonPath("$.refreshSeconds").value(20))
                .andExpect(jsonPath("$.serverTime").value("2026-11-22T12:00:00Z"));
    }

    @Test
    void everyRouteNeedsAnOcsPageAndCallsOn() throws Exception {
        open(new CallTestStore());

        mvc.perform(get("/api/andon").principal(CallTestStore.login(school.person("ada"))).header("Origin", CapstoneTestTeams.ORIGIN))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("origin_rejected"));
        school.store.properties.setEnabled(false);
        light("ada", CapstoneTestTeams.COMM, "{\"color\":\"RED\"}")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("calls_disabled"));
        assertFalse(school.jdbc.queryForObject("SELECT COUNT(*) FROM capstone_andon", Integer.class) > 0);
    }
}
