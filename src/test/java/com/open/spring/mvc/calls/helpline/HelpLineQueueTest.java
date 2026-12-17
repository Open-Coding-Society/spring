package com.open.spring.mvc.calls.helpline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.person.Person;

/**
 * The help line's queue and its TV section: team requests waiting in a course, by ticket number and team
 * name only. No student's name, no description, no lesson ever leaves Spring here, on a laptop or a TV.
 */
class HelpLineQueueTest {

    private HelpLineFixture line;
    private String comet;
    private String jarvis;

    @BeforeEach
    void setUp() {
        line = new HelpLineFixture(new CallTestStore());
        comet = line.ask("callstudent1", "csa", 4, "NORMAL");
        jarvis = line.ask("callstudent3", "csa", 9, "NORMAL");
        line.ask("callstudent2", "csa", 12, "NORMAL"); // individual: stays on the Help Desk board only
        line.link(comet, 12);
        line.link(jarvis, 13);
    }

    @AfterEach
    void tearDown() {
        line.close();
    }

    private String asJson(Object value) throws Exception {
        return new ObjectMapper().findAndRegisterModules().writeValueAsString(value);
    }

    @Test
    void theQueueHoldsTeamRequestsLongestWaitingFirst() throws Exception {
        line.mvc.perform(get("/api/calls/help-line/queue").param("course", "csa")
                .principal(CallTestStore.login(line.calls.people.findByUid("callmentor")))
                .header("Origin", "http://localhost:4500").header("X-Origin", "client"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.course").value("csa"))
                .andExpect(jsonPath("$.waiting").value(2))
                .andExpect(jsonPath("$.next").value("Jarvis3000"))
                .andExpect(jsonPath("$.teams[0].team").value("Jarvis3000"))
                .andExpect(jsonPath("$.teams[0].waitedMinutes").value(9))
                .andExpect(jsonPath("$.teams[1].team").value("OCS Comm and Cap"))
                .andExpect(jsonPath("$.teams[1].groupId").value(12));
    }

    @Test
    void noNameDescriptionOrLessonIsInTheQueue() throws Exception {
        String json = asJson(line.service.queue(line.calls.people.findByUid("callstudent2"), "csa"));

        assertFalse(json.contains("full name"), json);
        assertFalse(json.contains("secret description"), json);
        assertFalse(json.contains("callstudent"), json);
        assertFalse(json.contains("/csa/lessons/"), json);
    }

    @Test
    void anAnsweredOrVisitedRequestLeavesTheLine() {
        line.requests.get(comet).setStatus("MATCHED");
        assertEquals(1, line.service.queue(line.calls.people.findByUid("callteacher"), "csa").get("waiting"));

        line.store.markVisited(jarvis, "callmentor", "callmentor", line.now());
        assertEquals(0, line.service.queue(line.calls.people.findByUid("callteacher"), "csa").get("waiting"));
    }

    @Test
    void eachCourseHasItsOwnLine() {
        String csp = line.ask("callstudent4", "csp", 1, "NORMAL");
        line.link(csp, 13);

        assertEquals(1, line.service.queue(line.calls.people.findByUid("callteacher"), "csp").get("waiting"));
        assertEquals(2, line.service.queue(line.calls.people.findByUid("callteacher"), "csa").get("waiting"));
    }

    @Test
    void anUnknownCourseIsRefused() throws Exception {
        line.mvc.perform(get("/api/calls/help-line/queue").param("course", "<b>")
                .principal(CallTestStore.login(line.calls.people.findByUid("callteacher")))
                .header("Origin", "http://localhost:4500").header("X-Origin", "client"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("BAD_COURSE"));
    }

    @Test
    void aCourseRoomsTvShowsCountsAndTeamNamesOnly() throws Exception {
        CallRoomEntity csa = CallRoomEntity.forContext(CallContextType.COURSE, "CSA", "callteacher");

        Optional<Object> section = line.feed.feedFor(csa, line.now(), false);

        assertTrue(section.isPresent());
        @SuppressWarnings("unchecked")
        Map<String, Object> shown = (Map<String, Object>) section.get();
        assertEquals(2, shown.get("waiting"));
        assertEquals("Jarvis3000", shown.get("next"));
        assertEquals(List.of("Jarvis3000", "OCS Comm and Cap"),
                ((List<?>) shown.get("teams")).stream().map(team -> ((Map<?, ?>) team).get("team")).toList());
        String json = asJson(shown);
        assertFalse(json.contains("callstudent"), json);
        assertFalse(json.contains("description"), json);
        assertFalse(json.contains("requestId"), "the TV needs no request ids: " + json);
        assertEquals("helpLine", line.feed.name());
    }

    @Test
    void aTeamRoomOrAnEmptyLineAddsNothingToTheTv() {
        CallRoomEntity team = CallRoomEntity.forContext(CallContextType.GROUP, "12", "callstudent1");
        assertTrue(line.feed.feedFor(team, line.now(), true).isEmpty());

        line.requests.values().forEach(request -> request.setStatus("RESOLVED"));
        CallRoomEntity csa = CallRoomEntity.forContext(CallContextType.COURSE, "CSA", "callteacher");
        assertTrue(line.feed.feedFor(csa, line.now(), true).isEmpty());
    }

    @Test
    void withoutHelpDeskTheLineSaysSoAndTheTvShowsNothing() {
        HelpLineService alone = line.withoutHelpDesk();
        Person student = line.calls.people.findByUid("callstudent1");

        CallException refused = assertThrows(CallException.class, () -> alone.queue(student, "csa"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, refused.getStatus());
        assertEquals("HELP_DESK_UNAVAILABLE", refused.getReason());
        CallRoomEntity csa = CallRoomEntity.forContext(CallContextType.COURSE, "CSA", "callteacher");
        assertTrue(new HelpLineFeedSection(alone).feedFor(csa, line.now(), true).isEmpty());
    }
}
