package com.open.spring.mvc.capstone.advice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.open.spring.mvc.calls.CallTestStore;

/**
 * /api/advice as each role: a mentor who opted in logs advice for a team they mentor, the team sets its
 * public repo (owner/name only), a refresh reads GitHub (a stand-in here) within the hourly cap and the
 * per-repo cache and links commits that cite "advice #id", and team members link a github.com commit by hand.
 */
class AdviceHttpTest {

    private AdviceFixture advice;

    @BeforeEach
    void setUp() {
        advice = new AdviceFixture();
    }

    @AfterEach
    void tearDown() {
        advice.close();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String uid) throws Exception {
        return advice.mvc.perform(request.principal(CallTestStore.login(advice.calls.people.findByUid(uid)))
                .header("Origin", "http://localhost:4500").header("X-Origin", "client"));
    }

    private ResultActions write(MockHttpServletRequestBuilder request, String uid, String body) throws Exception {
        return send(request.contentType(MediaType.APPLICATION_JSON).content(body), uid);
    }

    private void optIn() throws Exception {
        write(put("/api/advice/me/opt-in"), "callmentor", "{\"optIn\":true}").andExpect(status().isOk());
    }

    private long logAdvice(String text) throws Exception {
        String body = write(post("/api/advice"), "callmentor", "{\"groupId\":12,\"text\":\"" + text + "\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));
    }

    @Test
    void onlyAMentorWhoOptedInLogsAdviceForTheirTeam() throws Exception {
        write(post("/api/advice"), "callmentor", "{\"groupId\":12,\"text\":\"Split the login form\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("NOT_OPTED_IN"));
        write(put("/api/advice/me/opt-in"), "callstudent1", "{\"optIn\":true}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_MENTOR"));
        optIn();

        write(post("/api/advice"), "callmentor", "{\"groupId\":12,\"text\":\"Split the login form\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("Split the login form"))
                .andExpect(jsonPath("$.mentor.name").value("callmentor"))
                .andExpect(jsonPath("$.receipts.length()").value(0));
        write(put("/api/advice/me/opt-in"), "callmentor2", "{\"optIn\":true}").andExpect(status().isOk());
        write(post("/api/advice"), "callmentor2", "{\"groupId\":12,\"text\":\"Hi\"}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_YOUR_TEAM"));
        write(post("/api/advice"), "callmentor", "{\"groupId\":12,\"text\":\"   \"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("BAD_TEXT"));
        write(post("/api/advice"), "callmentor", "{\"groupId\":12,\"text\":\"" + "x".repeat(301) + "\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("BAD_TEXT"));
    }

    @Test
    void theTeamSetsItsRepoAsOwnerAndNameOnly() throws Exception {
        write(put("/api/advice/repo"), "callstudent1", "{\"groupId\":12,\"repo\":\"Open-Coding-Society/pages\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.repo").value("Open-Coding-Society/pages"));
        for (String bad : new String[] {"https://github.com/a/b", "../etc", "a/b/c", "a b/c", "-a/b", "a/..", "a"}) {
            write(put("/api/advice/repo"), "callstudent1", "{\"groupId\":12,\"repo\":\"" + bad + "\"}")
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("BAD_REPO"));
        }
        write(put("/api/advice/repo"), "callstudent3", "{\"groupId\":12,\"repo\":\"x/y\"}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ON_THE_TEAM"));
    }

    @Test
    void aRefreshLinksTheCommitsThatCiteTheAdvice() throws Exception {
        optIn();
        long id = logAdvice("Split the login form");
        assertEquals(1L, id, "the fixture's first commit cites advice #1");
        write(put("/api/advice/repo"), "callstudent1", "{\"groupId\":12,\"repo\":\"Open-Coding-Society/pages\"}");

        write(post("/api/advice/refresh"), "callstudent2", "{\"groupId\":12}").andExpect(status().isOk())
                .andExpect(jsonPath("$.linked").value(1))
                .andExpect(jsonPath("$.cached").value(false));
        send(get("/api/advice").param("groupId", "12"), "callstudent2").andExpect(status().isOk())
                .andExpect(jsonPath("$.repo").value("Open-Coding-Society/pages"))
                .andExpect(jsonPath("$.advice[0].receipts.length()").value(1))
                .andExpect(jsonPath("$.advice[0].receipts[0].sha").value("12a552bd5bf05e26d90da19a14937ade91b99dbb"))
                .andExpect(jsonPath("$.advice[0].receipts[0].message").value("Split the login form into two steps (advice #1)"))
                .andExpect(jsonPath("$.advice[0].receipts[0].url")
                        .value("https://github.com/Open-Coding-Society/pages/commit/12a552bd5bf05e26d90da19a14937ade91b99dbb"));

        write(post("/api/advice/refresh"), "callmentor", "{\"groupId\":12}").andExpect(status().isOk())
                .andExpect(jsonPath("$.cached").value(true)).andExpect(jsonPath("$.linked").value(0));
        assertEquals(1, advice.gitHub.asked.size(), "within calls.github.cache-minutes the repo is not asked again");
        send(get("/api/advice").param("groupId", "12"), "callstudent3").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ON_THE_TEAM"));
        send(get("/api/advice").param("groupId", "12"), "callteacher").andExpect(status().isOk());
    }

    @Test
    void theFiftyFirstUncachedRefreshInAnHourWaits() throws Exception {
        for (int i = 1; i <= 50; i++) {
            write(put("/api/advice/repo"), "callstudent1", "{\"groupId\":12,\"repo\":\"team/repo-" + i + "\"}");
            write(post("/api/advice/refresh"), "callstudent1", "{\"groupId\":12}").andExpect(status().isOk());
        }
        write(put("/api/advice/repo"), "callstudent1", "{\"groupId\":12,\"repo\":\"team/repo-51\"}");

        write(post("/api/advice/refresh"), "callstudent1", "{\"groupId\":12}").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.reason").value("GITHUB_LIMIT"))
                .andExpect(header().string("Retry-After", "3600"));
        assertEquals(50, advice.gitHub.asked.size(), "the 51st never reached GitHub");

        advice.calls.scheduler.clock.advance(Duration.ofMinutes(61));
        write(post("/api/advice/refresh"), "callstudent1", "{\"groupId\":12}").andExpect(status().isOk());
    }

    @Test
    void gitHubsOwnLimitOrAnOutageKeepsTheReceiptsAlreadyLinked() throws Exception {
        optIn();
        logAdvice("Split the login form");
        write(put("/api/advice/repo"), "callstudent1", "{\"groupId\":12,\"repo\":\"Open-Coding-Society/pages\"}");
        write(post("/api/advice/refresh"), "callstudent1", "{\"groupId\":12}").andExpect(status().isOk());
        advice.calls.scheduler.clock.advance(Duration.ofMinutes(11));

        advice.gitHub.failure = new AdviceGitHub.Limited(900);
        write(post("/api/advice/refresh"), "callstudent1", "{\"groupId\":12}").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.reason").value("GITHUB_LIMIT")).andExpect(header().string("Retry-After", "900"));
        advice.calls.scheduler.clock.advance(Duration.ofSeconds(900)); // GitHub's Retry-After holds every read the server makes
        advice.gitHub.failure = new AdviceGitHub.Unreachable("timed out");
        write(post("/api/advice/refresh"), "callstudent1", "{\"groupId\":12}").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.reason").value("GITHUB_UNREACHABLE")).andExpect(header().exists("Retry-After"));
        advice.gitHub.failure = new AdviceGitHub.NotFound();
        write(post("/api/advice/refresh"), "callstudent1", "{\"groupId\":12}").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("REPO_NOT_FOUND"));

        send(get("/api/advice").param("groupId", "12"), "callstudent1")
                .andExpect(jsonPath("$.advice[0].receipts.length()").value(1));
    }

    @Test
    void aRefreshNeedsARepoAndATeamMember() throws Exception {
        write(post("/api/advice/refresh"), "callstudent1", "{\"groupId\":12}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("NO_REPO"));
        write(post("/api/advice/refresh"), "callstudent3", "{\"groupId\":12}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ON_THE_TEAM"));
    }

    @Test
    void aTeamMemberLinksAGithubCommitByHand() throws Exception {
        optIn();
        long id = logAdvice("Write the README first");
        write(put("/api/advice/repo"), "callstudent1", "{\"groupId\":12,\"repo\":\"Open-Coding-Society/pages\"}");
        String path = "/api/advice/" + id + "/receipt";

        write(post(path), "callstudent2", "{\"url\":\"https://github.com/Open-Coding-Society/pages/commit/47abe7320000\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.receipts[0].sha").value("47abe7320000"));
        write(post(path), "callstudent2", "{\"url\":\"https://github.com/Open-Coding-Society/pages/commit/47abe7320000\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.receipts.length()").value(1));
        for (String bad : new String[] {"https://evil.example/Open-Coding-Society/pages/commit/47abe73",
                "http://github.com/Open-Coding-Society/pages/commit/47abe73",
                "https://github.com/Open-Coding-Society/pages/pull/12",
                "https://github.com/Open-Coding-Society/pages/commit/zzzzzzz",
                "javascript:alert(1)"}) {
            write(post(path), "callstudent2", "{\"url\":\"" + bad + "\"}").andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.reason").value("BAD_COMMIT_URL"));
        }
        write(post(path), "callstudent2", "{\"url\":\"https://github.com/someone/else/commit/47abe73\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("NOT_TEAM_REPO"));
        write(post(path), "callstudent3", "{\"url\":\"https://github.com/Open-Coding-Society/pages/commit/47abe73\"}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_ON_THE_TEAM"));
        write(post(path), "callmentor", "{\"url\":\"https://github.com/Open-Coding-Society/pages/commit/47abe73\"}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_STUDENT"));
        write(post("/api/advice/999/receipt"), "callstudent2", "{\"url\":\"https://github.com/a/b/commit/47abe73\"}")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("ADVICE_NOT_FOUND"));
    }
}
