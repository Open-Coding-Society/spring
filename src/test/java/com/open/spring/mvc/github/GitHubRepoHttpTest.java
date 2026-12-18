package com.open.spring.mvc.github;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.open.spring.mvc.calls.CallTestStore;

/**
 * GET /api/github/repo/{groupId} as each role: the team's students, its approved mentors and staff read what
 * GitHub says about the repo the team saved (advice's repo setting); anyone else is refused before GitHub is
 * asked, and every GitHub refusal is the code a page turns into its sentence.
 */
class GitHubRepoHttpTest {

    private static final String REPO = "/repos/ocs-demo/comm-and-cap";
    private static final String PATH = "/api/github/repo/12";

    private GitHubFixture github;

    @BeforeEach
    void setUp() {
        github = new GitHubFixture();
        github.gitHub.answer(REPO, 200, "repo.json");
        github.gitHub.answer(REPO + "/languages", 200, "languages.json");
    }

    @AfterEach
    void tearDown() {
        github.close();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String uid) throws Exception {
        if (uid != null) {
            request.principal(CallTestStore.login(github.calls.people.findByUid(uid)));
        }
        return github.mvc().perform(request.header("Origin", "http://localhost:4500").header("X-Origin", "client"));
    }

    @Test
    void aTeamMemberReadsWhatGitHubSaysAboutTheTeamsRepo() throws Exception {
        send(get(PATH), "callstudent1").andExpect(status().isOk())
                .andExpect(jsonPath("$.groupId").value(12))
                .andExpect(jsonPath("$.repo").value("ocs-demo/comm-and-cap"))
                .andExpect(jsonPath("$.public").value(true))
                .andExpect(jsonPath("$.defaultBranch").value("main"))
                .andExpect(jsonPath("$.description").value("Team site and planner for OCS Comm and Cap"))
                .andExpect(jsonPath("$.homepage").value("https://ocs-demo.github.io/comm-and-cap/"))
                .andExpect(jsonPath("$.hasPages").value(true))
                .andExpect(jsonPath("$.languages.length()").value(3))
                .andExpect(jsonPath("$.languages[0]").value("Java"))
                .andExpect(jsonPath("$.languages[2]").value("SCSS"))
                .andExpect(jsonPath("$.pushedAt").value("2026-12-16T21:39:58Z"))
                .andExpect(jsonPath("$.stale").value(false))
                .andExpect(jsonPath("$.asOf").exists());
        send(get(PATH), "callstudent2").andExpect(status().isOk());
        assertEquals(1, github.gitHub.count(REPO), "the second read is the copy kept for cache-minutes");
    }

    @Test
    void theTeamsApprovedMentorAndStaffReadItAndNoOneElse() throws Exception {
        send(get(PATH), "callmentor").andExpect(status().isOk()).andExpect(jsonPath("$.repo").value("ocs-demo/comm-and-cap"));
        send(get(PATH), "callteacher").andExpect(status().isOk());

        send(get(PATH), "callstudent3").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ON_THE_TEAM"));
        send(get(PATH), "callmentor2").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ON_THE_TEAM"));
        send(get(PATH), null).andExpect(status().isUnauthorized());
        send(get("/api/github/repo/99"), "callteacher").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("GROUP_NOT_FOUND"));
        assertEquals(2, github.gitHub.count(REPO) + github.gitHub.count(REPO + "/languages"),
                "refused people cost GitHub nothing");
    }

    @Test
    void aTeamThatHasntSavedARepoIsToldWhereToAddIt() throws Exception {
        send(get("/api/github/repo/13"), "callstudent3").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("GITHUB_NO_REPO"));
    }

    @Test
    void aPrivateRepoIsRefusedEvenWithTheSchoolsToken() throws Exception {
        github.withToken("ghp_fixtureToken0123456789abcdefghijklmnop");
        github.gitHub.answer(REPO, 200, "repo-private.json");

        send(get(PATH), "callstudent1").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("GITHUB_REPO_PRIVATE"));
        assertEquals(0, github.gitHub.count(REPO + "/languages"), "nothing in it is read");
    }

    @Test
    void whenGitHubsLimitIsUsedUpThePageGetsTheLastCopyAndWhenToTryAgain() throws Exception {
        send(get(PATH), "callstudent1").andExpect(status().isOk());
        String firstAsOf = github.calls.scheduler.clock.instant().toString();
        github.calls.scheduler.clock.advance(Duration.ofMinutes(11));
        Instant reset = github.calls.scheduler.clock.instant().plus(Duration.ofMinutes(20));
        github.gitHub.answer(REPO, request -> new GitHubStub.Answer(403,
                GitHubStub.pairs("x-ratelimit-remaining", "0", "x-ratelimit-reset", String.valueOf(reset.getEpochSecond())),
                "{\"message\":\"API rate limit exceeded\"}".getBytes(StandardCharsets.UTF_8), false));

        send(get(PATH), "callstudent1").andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1200"))
                .andExpect(jsonPath("$.reason").value("GITHUB_BUSY"))
                .andExpect(jsonPath("$.stale").value(true))
                .andExpect(jsonPath("$.asOf").value(firstAsOf))
                .andExpect(jsonPath("$.copy.repo").value("ocs-demo/comm-and-cap"))
                .andExpect(jsonPath("$.copy.languages[0]").value("Java"));
    }

    @Test
    void anOutageWithoutACopyIsUnreachableWithAMinuteToWait() throws Exception {
        github.gitHub.answer(REPO, request -> new GitHubStub.Answer(502, Map.of(), "<html>down</html>".getBytes(StandardCharsets.UTF_8), false));

        send(get(PATH), "callstudent1").andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.reason").value("GITHUB_UNREACHABLE"))
                .andExpect(jsonPath("$.stale").doesNotExist())
                .andExpect(jsonPath("$.copy").doesNotExist());
    }

    @Test
    void aRepoGitHubNoLongerHasIsNotFound() throws Exception {
        github.gitHub.answer(REPO, 404, null);
        send(get(PATH), "callstudent1").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("GITHUB_NOT_FOUND"));
    }

    @Test
    void theLanguagesAreLeftOutWhenOnlyThatReadFails() throws Exception {
        github.gitHub.answer(REPO + "/languages", request -> new GitHubStub.Answer(502, Map.of(), null, false));
        send(get(PATH), "callstudent1").andExpect(status().isOk())
                .andExpect(jsonPath("$.repo").value("ocs-demo/comm-and-cap"))
                .andExpect(jsonPath("$.languages.length()").value(0));
    }

    @Test
    void aHomepageThatIsntAWebAddressIsLeftOut() throws Exception {
        String repo = new String(GitHubStub.fixture("repo.json"), StandardCharsets.UTF_8)
                .replace("https://ocs-demo.github.io/comm-and-cap/", "javascript:alert(1)");
        github.gitHub.answer(REPO, request -> new GitHubStub.Answer(200, Map.of(), repo.getBytes(StandardCharsets.UTF_8), false));
        send(get(PATH), "callstudent1").andExpect(status().isOk()).andExpect(jsonPath("$.homepage").isEmpty());
    }

    @Test
    void turnedOffNoOneReadsAndGitHubIsNeverAsked() throws Exception {
        github.properties.setEnabled(false);
        send(get(PATH), "callstudent1").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("GITHUB_OFF"));
        github.calls.properties.setEnabled(false);
        send(get(PATH), "callstudent1").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("calls_disabled"));
        assertEquals(0, github.gitHub.asked.size());
    }
}
