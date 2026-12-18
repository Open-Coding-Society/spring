package com.open.spring.mvc.capstone.advice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.open.spring.mvc.calls.ManualCallScheduler;
import com.open.spring.mvc.github.GitHubApi;
import com.open.spring.mvc.github.GitHubBudget;
import com.open.spring.mvc.github.GitHubCache;
import com.open.spring.mvc.github.GitHubProperties;
import com.open.spring.mvc.github.GitHubReader;
import com.open.spring.mvc.github.GitHubStub;

/**
 * Advice reads a repo's commits through the server's one GitHubReader (its cache, its budget and its rules:
 * GitHub's API only, no redirect, the school's token only when set) and turns the reader's refusals into the
 * ones advice answers with.
 */
class GitHubCommitsClientTest {

    private static final String COMMITS = "/repos/Open-Coding-Society/pages/commits?per_page=50";

    private final ManualCallScheduler.TestClock clock = new ManualCallScheduler().clock;
    private final GitHubProperties properties = new GitHubProperties();
    private final GitHubStub gitHub = new GitHubStub();

    @AfterEach
    void stop() {
        gitHub.close();
    }

    private GitHubCommitsClient client(String token) {
        GitHubApi api = new GitHubApi(gitHub.baseUrl(), token);
        return new GitHubCommitsClient(new GitHubReader(properties, api, new GitHubBudget(properties, api.hasToken(), clock),
                new GitHubCache(properties, clock), clock));
    }

    private void answerCommits(String json) {
        gitHub.answer(COMMITS, request -> new GitHubStub.Answer(200, Map.of(), json.getBytes(StandardCharsets.UTF_8), false));
    }

    @Test
    void itReadsTheLatestCommitsThroughTheReaderWithoutAToken() {
        answerCommits(AdviceFixture.fixtureJson());

        AdviceGitHub.Latest latest = client("").latestCommits("Open-Coding-Society/pages", 50);

        assertEquals(1, gitHub.count(COMMITS));
        assertNull(gitHub.asked.get(0).header("Authorization"));
        assertFalse(latest.cached());
        assertEquals(3, latest.commits().size());
        AdviceGitHub.Commit first = latest.commits().get(0);
        assertEquals("12a552bd5bf05e26d90da19a14937ade91b99dbb", first.sha());
        assertEquals("Split the login form into two steps (advice #1)", first.message());
        assertEquals("https://github.com/Open-Coding-Society/pages/commit/12a552bd5bf05e26d90da19a14937ade91b99dbb", first.url());
        assertEquals(Instant.parse("2026-12-16T18:30:00Z"), first.committedAt());
        assertNull(first.author(), "a commit without a GitHub account has no login");
    }

    @Test
    void aRepeatReadWithinCacheMinutesIsTheKeptCopy() {
        answerCommits(AdviceFixture.fixtureJson());
        GitHubCommitsClient client = client("");
        client.latestCommits("Open-Coding-Society/pages", 50);

        assertTrue(client.latestCommits("Open-Coding-Society/pages", 50).cached());
        assertEquals(1, gitHub.count(COMMITS));
    }

    @Test
    void aCommitWithoutAShaIsSkippedAndALinkOffGitHubIsDropped() {
        answerCommits("[{\"sha\":\"not-a-sha\",\"commit\":{\"message\":\"advice #1\"}},"
                + "{\"sha\":\"47abe7329204cf7e76fc8235f096b186be7e93c7\",\"html_url\":\"https://evil.example/x\","
                + "\"commit\":{\"message\":\"Fix it (advice #1)\"},\"author\":{\"login\":\"callstudent2-gh\"}}]");

        List<AdviceGitHub.Commit> commits = client("").latestCommits("Open-Coding-Society/pages", 50).commits();

        assertEquals(1, commits.size());
        assertNull(commits.get(0).url());
        assertEquals("callstudent2-gh", commits.get(0).author());
    }

    @Test
    void theReadersRefusalsBecomeAdvicesOwn() {
        gitHub.answer(COMMITS, request -> new GitHubStub.Answer(429, Map.of("Retry-After", "900"), null, false));
        assertEquals(900, assertThrows(AdviceGitHub.Limited.class,
                () -> client("").latestCommits("Open-Coding-Society/pages", 50)).retryAfterSeconds());

        gitHub.answer(COMMITS, request -> new GitHubStub.Answer(502, Map.of(), null, false));
        assertThrows(AdviceGitHub.Unreachable.class, () -> client("").latestCommits("Open-Coding-Society/pages", 50));

        gitHub.answer(COMMITS, 404, null);
        assertThrows(AdviceGitHub.NotFound.class, () -> client("").latestCommits("Open-Coding-Society/pages", 50));

        gitHub.answer("/repos/Open-Coding-Society/pages", 200, "repo-private.json");
        assertThrows(AdviceGitHub.NotFound.class, () -> client("ghp_fixtureToken0123456789abcdefghijklmnop")
                .latestCommits("Open-Coding-Society/pages", 50), "a private repo is no public repo of that name");

        properties.setEnabled(false);
        assertThrows(AdviceGitHub.Off.class, () -> client("").latestCommits("Open-Coding-Society/pages", 50));
        properties.setEnabled(true);
        assertThrows(AdviceGitHub.NotFound.class, () -> client("").latestCommits("not a repo", 50));
    }

    @Test
    void theCitationsInAMessageAreItsAdviceNumbers() {
        assertEquals(List.of(1L, 12L), AdviceService.citedAdvice("Split the form (advice #1), see Advice #12 and advice#12"));
        assertEquals(List.of(), AdviceService.citedAdvice("nothing about advise #3 or #4 here"));
    }
}
