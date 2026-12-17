package com.open.spring.mvc.capstone.matching;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.open.spring.mvc.calls.CallExceptionHandler;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.groups.CapstoneGroupMap;
import com.open.spring.mvc.person.Person;

/**
 * Match night as each role: mentors rank teams and a team's students rank mentors (at most matching.max-ranked),
 * staff read the stable proposal (matching.mentor-capacity teams per mentor) and confirm pairs, and confirming
 * goes through the existing Capstone mentor approval for exactly the pairs confirmed.
 */
class MatchingTest {

    /** The calls exception handler once spring-kit adds MatchingPackage; abstract so no component scan finds it. */
    @RestControllerAdvice(basePackageClasses = MatchingPackage.class)
    abstract static class MatchingRefusals extends CallExceptionHandler {
        MatchingRefusals(CallsProperties properties) {
            super(new StaticListableBeanFactory(Map.of("callsProperties", properties)).getBeanProvider(CallsProperties.class));
        }
    }

    private static final String COMM = "/capstone/communication-system/";
    private static final String JARVIS = "/capstone/jarvis/";

    private final List<String> approved = new ArrayList<>();
    private SingleConnectionDataSource dataSource;
    private CallTestStore calls;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        calls = new CallTestStore();
        Person s1 = calls.person(1, "callstudent1", "ROLE_USER", "ROLE_STUDENT");
        Person s2 = calls.person(2, "callstudent2", "ROLE_USER", "ROLE_STUDENT");
        Person m1 = calls.person(3, "callmentor", "ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
        calls.person(4, "callteacher", "ROLE_USER", "ROLE_TEACHER");
        Person m2 = calls.person(5, "callmentor2", "ROLE_USER", "ROLE_MENTOR");
        Person s3 = calls.person(7, "callstudent3", "ROLE_USER", "ROLE_STUDENT");
        Person s4 = calls.person(8, "callstudent4", "ROLE_USER", "ROLE_STUDENT");
        calls.group(12, "OCS Comm and Cap", s1, s2);
        calls.group(13, "Jarvis3000", s3, s4);
        when(calls.people.findPeopleWithRole("ROLE_MENTOR")).thenReturn(List.of(m1, m2));
        dataSource = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        new MatchingTableInitializer(jdbc, calls.properties).initialize();
        MatchingProperties properties = new MatchingProperties();
        MatchApprovals approvals = (mentorUid, project, staffUid) -> {
            approved.add(mentorUid + "->" + project + " by " + staffUid);
            return new MatchApprovals.Approval("approved", project.equals(COMM) ? "OCS Comm and Cap" : "Jarvis3000", null);
        };
        MatchingService service = new MatchingService(new MatchingStore(jdbc), properties,
                new CapstoneGroupMap("{\"" + COMM + "\":\"OCS Comm and Cap\",\"" + JARVIS + "\":\"Jarvis3000\"}"),
                calls.groups, calls.people, approvals, calls.scheduler.clock);
        mvc = MockMvcBuilders.standaloneSetup(new MatchingApiRestController(calls.controller(), service))
                .setControllerAdvice(new MatchingRefusals(calls.properties) {
                })
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
    }

    @AfterEach
    void tearDown() {
        dataSource.destroy();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String uid) throws Exception {
        return mvc.perform(request.principal(CallTestStore.login(calls.people.findByUid(uid)))
                .header("Origin", "http://localhost:4500").header("X-Origin", "client"));
    }

    private ResultActions sheet(String uid, String body) throws Exception {
        return send(put("/api/matching/demo-day/sheet").contentType(MediaType.APPLICATION_JSON).content(body), uid);
    }

    @Test
    void everyoneRanksAndStaffSeeTheStableProposal() throws Exception {
        sheet("callmentor", "{\"ranking\":[\"" + JARVIS + "\",\"" + COMM + "\"]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.side").value("mentor")).andExpect(jsonPath("$.ranking[0]").value(JARVIS));
        sheet("callmentor2", "{\"ranking\":[\"" + COMM + "\"]}").andExpect(status().isOk());
        sheet("callstudent1", "{\"project\":\"" + COMM + "\",\"ranking\":[\"callmentor\",\"callmentor2\"]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.side").value("team"));
        sheet("callstudent4", "{\"project\":\"" + JARVIS + "\",\"ranking\":[\"callmentor\"]}").andExpect(status().isOk());
        send(get("/api/matching/demo-day/sheet").param("project", COMM), "callstudent2").andExpect(status().isOk())
                .andExpect(jsonPath("$.ranking[1]").value("callmentor2"));

        send(get("/api/matching/demo-day/proposal"), "callteacher").andExpect(status().isOk())
                .andExpect(jsonPath("$.pairs.length()").value(2))
                .andExpect(jsonPath("$.pairs[0].project").value(COMM))
                .andExpect(jsonPath("$.pairs[0].team").value("OCS Comm and Cap"))
                .andExpect(jsonPath("$.pairs[0].mentor.uid").value("callmentor"))
                .andExpect(jsonPath("$.pairs[0].teamRank").value(1))
                .andExpect(jsonPath("$.pairs[0].mentorRank").value(2))
                .andExpect(jsonPath("$.pairs[1].project").value(JARVIS))
                .andExpect(jsonPath("$.pairs[1].mentor.uid").value("callmentor"))
                .andExpect(jsonPath("$.capacity").value(2));
    }

    @Test
    void theCandidatesAreTheTeamsAndTheMentors() throws Exception {
        send(get("/api/matching/demo-day/candidates"), "callstudent1").andExpect(status().isOk())
                .andExpect(jsonPath("$.teams[0].project").value(COMM))
                .andExpect(jsonPath("$.teams[0].team").value("OCS Comm and Cap"))
                .andExpect(jsonPath("$.mentors.length()").value(2))
                .andExpect(jsonPath("$.maxRanked").value(10));
    }

    @Test
    void aSheetStaysWithinItsLimits() throws Exception {
        StringBuilder eleven = new StringBuilder("{\"ranking\":[");
        for (int i = 0; i < 11; i++) {
            eleven.append(i == 0 ? "" : ",").append("\"/capstone/t").append(i).append("/\"");
        }
        sheet("callmentor", eleven + "]}").andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("TOO_MANY_RANKED"));
        sheet("callmentor", "{\"ranking\":[\"" + COMM + "\",\"" + COMM + "\"]}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("DUPLICATE_RANKING"));
        sheet("callmentor", "{\"ranking\":[\"/capstone/nope/\"]}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("UNKNOWN_TEAM"));
        sheet("callstudent1", "{\"project\":\"" + COMM + "\",\"ranking\":[\"callteacher\"]}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("UNKNOWN_MENTOR"));
        sheet("callstudent3", "{\"project\":\"" + COMM + "\",\"ranking\":[\"callmentor\"]}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ON_THE_TEAM"));
        sheet("callteacher", "{\"ranking\":[]}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_PARTICIPANT"));
        send(put("/api/matching/Demo%20Day/sheet").contentType(MediaType.APPLICATION_JSON).content("{\"ranking\":[]}"),
                "callmentor").andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("BAD_EVENT"));
    }

    @Test
    void onlyStaffProposeAndConfirmThroughTheMentorApproval() throws Exception {
        send(get("/api/matching/demo-day/proposal"), "callmentor").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_STAFF"));
        String pairs = "{\"pairs\":[{\"project\":\"" + COMM + "\",\"mentorUid\":\"callmentor2\"}]}";
        send(post("/api/matching/demo-day/confirm").contentType(MediaType.APPLICATION_JSON).content(pairs), "callstudent1")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_STAFF"));
        send(post("/api/matching/demo-day/confirm").contentType(MediaType.APPLICATION_JSON)
                .content("{\"pairs\":[{\"project\":\"" + COMM + "\",\"mentorUid\":\"callstudent1\"}]}"), "callteacher")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("UNKNOWN_MENTOR"));
        assertEquals(List.of(), approved, "a refused confirm approves no one");

        send(post("/api/matching/demo-day/confirm").contentType(MediaType.APPLICATION_JSON).content(pairs), "callteacher")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.confirmed[0].status").value("approved"))
                .andExpect(jsonPath("$.confirmed[0].group").value("OCS Comm and Cap"));
        assertEquals(List.of("callmentor2->" + COMM + " by callteacher"), approved);
        send(get("/api/matching/demo-day/proposal"), "callteacher")
                .andExpect(jsonPath("$.confirmed[0].project").value(COMM))
                .andExpect(jsonPath("$.confirmed[0].mentorUid").value("callmentor2"));
    }
}
