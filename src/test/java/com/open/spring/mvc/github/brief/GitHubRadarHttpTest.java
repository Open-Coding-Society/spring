package com.open.spring.mvc.github.brief;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.open.spring.mvc.github.GitHubStub;

/**
 * GET /api/github/radar: the open pull requests in the repos of a mentor's approved teams (staff: the teams of
 * their courses) that ask someone for a review or carry calls.github.review-label, oldest first. The page keeps the
 * mentor's own GitHub login and picks the rows that ask them, so the login never reaches Spring.
 */
class GitHubRadarHttpTest {

    private static final String PATH = "/api/github/radar";

    private GitHubBriefFixture github;

    @BeforeEach
    void setUp() {
        github = new GitHubBriefFixture();
    }

    @AfterEach
    void tearDown() {
        github.close();
    }

    @Test
    void aMentorSeesThePullRequestsWaitingInTheirTeamsOldestFirst() throws Exception {
        github.send(get(PATH), "callmentor").andExpect(status().isOk())
                .andExpect(jsonPath("$.label").value("mentor-review"))
                .andExpect(jsonPath("$.refreshMinutes").value(10))
                .andExpect(jsonPath("$.live").value(false))
                .andExpect(jsonPath("$.stale").value(false))
                .andExpect(jsonPath("$.rows.length()").value(3))
                .andExpect(jsonPath("$.rows[0].team").value("Jarvis3000"))
                .andExpect(jsonPath("$.rows[0].number").value(3))
                .andExpect(jsonPath("$.rows[0].days").value(21))
                .andExpect(jsonPath("$.rows[0].reviewers[0]").value("callmentor"))
                .andExpect(jsonPath("$.rows[1].team").value("OCS Comm and Cap"))
                .andExpect(jsonPath("$.rows[1].number").value(7))
                .andExpect(jsonPath("$.rows[1].groupId").value(12))
                .andExpect(jsonPath("$.rows[1].url").value("https://github.com/ocs-demo/comm-and-cap/pull/7"))
                .andExpect(jsonPath("$.rows[1].checks.state").value("failing"))
                .andExpect(jsonPath("$.rows[2].number").value(4))
                .andExpect(jsonPath("$.rows[2].labelled").value(true))
                .andExpect(jsonPath("$.rows[2].reviewers.length()").value(0));
        assertEquals(0, github.gitHub.count(GitHubBriefFixture.SOLO + "/pulls?state=open&sort=created&direction=desc&per_page=100"),
                "a team the mentor isn't approved for is never read");
    }

    @Test
    void staffSeeTheTeamsOfTheirCoursesAndEveryoneElseIsRefused() throws Exception {
        github.send(get(PATH), "callteacher").andExpect(status().isOk())
                .andExpect(jsonPath("$.rows.length()").value(2))
                .andExpect(jsonPath("$.rows[0].team").value("OCS Comm and Cap"));

        github.send(get(PATH), "callstudent1").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_MENTOR"));
        github.send(get(PATH), null).andExpect(status().isUnauthorized());
    }

    @Test
    void aMentorWithNoTeamsHasNothingWaiting() throws Exception {
        github.send(get(PATH), "callmentor2").andExpect(status().isOk()).andExpect(jsonPath("$.rows.length()").value(0));
        assertEquals(0, github.gitHub.asked.size());
    }

    @Test
    void aRepoGitHubCantReadNowIsLeftOutAndTheRestStillShow() throws Exception {
        github.gitHub.answer(GitHubBriefFixture.NOVA + "/pulls?state=open&sort=created&direction=desc&per_page=100",
                request -> new GitHubStub.Answer(502, Map.of(), "down".getBytes(StandardCharsets.UTF_8), false));

        github.send(get(PATH), "callmentor").andExpect(status().isOk())
                .andExpect(jsonPath("$.rows.length()").value(2))
                .andExpect(jsonPath("$.rows[0].number").value(7))
                .andExpect(jsonPath("$.unread").value(1));
    }

    @Test
    void aBackgroundRefreshWithoutTheSchoolsTokenNeverAsksGitHub() throws Exception {
        github.send(get(PATH + "?background=true"), "callmentor").andExpect(status().isOk())
                .andExpect(jsonPath("$.rows.length()").value(0))
                .andExpect(jsonPath("$.unread").value(2));
        assertTrue(github.gitHub.asked.isEmpty(), github.gitHub.asked.toString());
    }

    @Test
    void turnedOffTheRadarIsGitHubOff() throws Exception {
        github.properties.setEnabled(false);
        github.send(get(PATH), "callmentor").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("GITHUB_OFF"));
    }
}
