package com.open.spring.mvc.github.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubException;

/**
 * Ready for Night at the Museum? Six checks read from GitHub's own fields (never the team's site): a README, a
 * description, a homepage or GitHub Pages, the default branch's checks passing (or none), a push within
 * capstone.ready.stale-days, and no pull request open longer than capstone.ready.pr-days. Each item says what
 * the page needs to word its advice. Read for the team's students, its approved mentors and staff.
 */
class GitHubReadyTest {

    private static final String PATH = "/api/github/ready/12";

    private ShowcaseFixture school;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        school = new ShowcaseFixture();
        mvc = school.mvc();
        school.github.push("h1", "Latest", school.now().minus(Duration.ofDays(1)));
    }

    @AfterEach
    void tearDown() {
        school.close();
    }

    private static GitHubReadyChecklist.Item item(List<GitHubReadyChecklist.Item> items, String id) {
        return items.stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void aTeamThatDidEverythingPassesAllSix() throws Exception {
        school.send(mvc, get(PATH), "ada").andExpect(status().isOk())
                .andExpect(jsonPath("$.groupId").value(12))
                .andExpect(jsonPath("$.repo").value("ocs-demo/comm-and-cap"))
                .andExpect(jsonPath("$.passed").value(6))
                .andExpect(jsonPath("$.total").value(6))
                .andExpect(jsonPath("$.items.length()").value(6))
                .andExpect(jsonPath("$.items[0].id").value("readme"))
                .andExpect(jsonPath("$.items[5].id").value("pulls"))
                .andExpect(jsonPath("$.stale").value(false));
        assertTrue(school.github.priorities.stream().allMatch(priority -> priority == Priority.ASKED),
                "someone is waiting for the checklist");
    }

    @Test
    void eachMissingThingIsAnItemWithWhatThePageNeedsToSayIt() {
        Instant now = Instant.parse("2026-12-16T20:00:00Z");
        var repo = FakeShowcaseGitHub.repo(" ", null, false, now.minus(Duration.ofDays(9)));
        var pulls = List.of(FakeShowcaseGitHub.open(7, "Login steps", now.minus(Duration.ofDays(16))),
                FakeShowcaseGitHub.open(9, "Docs", now.minus(Duration.ofDays(2))));
        var checks = FakeShowcaseGitHub.checks("success", "failure");

        List<GitHubReadyChecklist.Item> items = GitHubReadyChecklist.check(repo, false, checks, pulls, now, 7, 14);

        assertEquals(List.of("readme", "description", "homepage", "checks", "pushed", "pulls"),
                items.stream().map(GitHubReadyChecklist.Item::id).toList());
        assertTrue(items.stream().noneMatch(GitHubReadyChecklist.Item::ok));
        assertEquals(Map.of("state", "failing", "branch", "main", "failing", List.of("check-2")), item(items, "checks").detail());
        assertEquals(Map.of("days", 9L), item(items, "pushed").detail());
        assertEquals(Map.of("number", 7, "days", 16L, "count", 1), item(items, "pulls").detail());
    }

    @Test
    void githubPagesCountsAsAHomepageAndNoChecksIsFine() {
        Instant now = Instant.parse("2026-12-16T20:00:00Z");
        var repo = FakeShowcaseGitHub.repo("A planner", "", true, now);

        List<GitHubReadyChecklist.Item> items = GitHubReadyChecklist.check(repo, true, null, List.of(), now, 7, 14);

        assertTrue(item(items, "homepage").ok());
        assertTrue(item(items, "checks").ok());
        assertEquals("none", item(items, "checks").detail().get("state"));
        assertTrue(item(items, "pulls").ok());
    }

    @Test
    void aHomepageThatIsntAWebAddressDoesntCount() {
        Instant now = Instant.parse("2026-12-16T20:00:00Z");
        var repo = FakeShowcaseGitHub.repo("A planner", "javascript:alert(1)", false, now);

        assertEquals(false, item(GitHubReadyChecklist.check(repo, true, null, List.of(), now, 7, 14), "homepage").ok());
    }

    @Test
    void checksStillRunningAreNotReadyYet() {
        Instant now = Instant.parse("2026-12-16T20:00:00Z");
        var repo = FakeShowcaseGitHub.repo("A planner", "https://example.org/", false, now);

        GitHubReadyChecklist.Item checks = item(GitHubReadyChecklist.check(repo, true,
                FakeShowcaseGitHub.checks("success", null), List.of(), now, 7, 14), "checks");
        assertEquals(false, checks.ok());
        assertEquals("pending", checks.detail().get("state"));
    }

    @Test
    void theTeamsMentorAndStaffReadItAndNoOneElse() throws Exception {
        school.send(mvc, get(PATH), "callmentor").andExpect(status().isOk());
        school.send(mvc, get(PATH), "avery").andExpect(status().isOk());
        school.send(mvc, get(PATH), "rory").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ON_THE_TEAM"));
        school.send(mvc, get(PATH), null).andExpect(status().isUnauthorized());
        school.send(mvc, get("/api/github/ready/13"), "rory").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("GITHUB_NO_REPO"));
    }

    @Test
    void whenGitHubIsBusyThePageGetsTheLastChecklistAndWhenToTryAgain() throws Exception {
        school.send(mvc, get(PATH), "ada").andExpect(status().isOk());
        school.github.refuse = new GitHubException(GitHubException.Code.BUSY, 600);

        school.send(mvc, get(PATH), "ada").andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "600"))
                .andExpect(jsonPath("$.reason").value("GITHUB_BUSY"))
                .andExpect(jsonPath("$.stale").value(true))
                .andExpect(jsonPath("$.copy.passed").value(6));
    }

    @Test
    void githubTurnedOffIsGitHubOff() throws Exception {
        school.github.on = false;
        school.send(mvc, get(PATH), "ada").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("GITHUB_OFF"));
    }
}
