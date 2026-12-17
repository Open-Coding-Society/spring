package com.open.spring.mvc.calls.helpline;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import com.open.spring.mvc.calls.CallTestStore;

/**
 * POST /api/calls/help-line/requests/{id}/team {groupId}: right after filing an ordinary Help Desk
 * request, its student puts it on their capstone team's help line. Only the request's own student, only
 * a student (not a mentor or teacher), only a capstone team they are on, only while it waits, only once.
 */
class HelpLineTeamLinkTest {

    private HelpLineFixture line;
    private String request;

    @BeforeEach
    void setUp() {
        line = new HelpLineFixture(new CallTestStore());
        request = line.ask("callstudent1", "csa", 2, "NORMAL");
    }

    @AfterEach
    void tearDown() {
        line.close();
    }

    private ResultActions link(String uid, String requestId, String body) throws Exception {
        return line.mvc.perform(post("/api/calls/help-line/requests/" + requestId + "/team")
                .contentType(MediaType.APPLICATION_JSON).content(body)
                .principal(CallTestStore.login(line.calls.people.findByUid(uid)))
                .header("Origin", "http://localhost:4500").header("X-Origin", "client"));
    }

    @Test
    void theStudentPutsTheirRequestOnTheirTeamsLine() throws Exception {
        link("callstudent1", request, "{\"groupId\":12}").andExpect(status().isOk())
                .andExpect(jsonPath("$.ticket").isNumber())
                .andExpect(jsonPath("$.team").value("OCS Comm and Cap"))
                .andExpect(jsonPath("$.groupId").value(12))
                .andExpect(jsonPath("$.requestId").value(request));
        link("callstudent1", request, "{\"groupId\":12}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("ALREADY_LINKED"));
    }

    @Test
    void onlyTheRequestsOwnStudent() throws Exception {
        link("callstudent2", request, "{\"groupId\":12}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_YOUR_REQUEST"));
    }

    @Test
    void mentorsAndTeachersCannotLinkRequests() throws Exception {
        String mentors = line.ask("callmentor", "csa", 1, "NORMAL");
        link("callmentor", mentors, "{\"groupId\":12}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_STUDENT"));
        String teachers = line.ask("callteacher", "csa", 1, "NORMAL");
        link("callteacher", teachers, "{\"groupId\":12}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_STUDENT"));
    }

    @Test
    void onlyACapstoneTeamTheStudentIsOn() throws Exception {
        link("callstudent1", request, "{\"groupId\":13}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ON_THE_TEAM"));
        link("callstudent1", request, "{\"groupId\":20}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("NOT_A_TEAM"));
        link("callstudent1", request, "{\"groupId\":99}").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("GROUP_NOT_FOUND"));
        link("callstudent1", request, "{}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("GROUP_REQUIRED"));
    }

    @Test
    void onlyARequestThatIsStillWaiting() throws Exception {
        line.requests.get(request).setStatus("RESOLVED");
        link("callstudent1", request, "{\"groupId\":12}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("NOT_WAITING"));
        link("callstudent1", "no-such-request", "{\"groupId\":12}").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("REQUEST_NOT_FOUND"));
    }
}
