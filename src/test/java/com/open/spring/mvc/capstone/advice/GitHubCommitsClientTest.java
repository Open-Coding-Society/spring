package com.open.spring.mvc.capstone.advice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The real GitHub client: only https://api.github.com, never a redirect, no token unless one is set. */
class GitHubCommitsClientTest {

    @Test
    void itAsksOnlyGithubsApiForARepoOfTheStrictPattern() {
        assertEquals(URI.create("https://api.github.com/repos/Open-Coding-Society/pages/commits?per_page=50"),
                GitHubCommitsClient.commitsUri("Open-Coding-Society/pages", 50));
        assertThrows(IllegalArgumentException.class, () -> GitHubCommitsClient.commitsUri("evil.example/../x", 50));
        assertThrows(IllegalArgumentException.class, () -> GitHubCommitsClient.commitsUri("a/b?x=1", 50));
        assertEquals(URI.create("https://api.github.com/repos/a/b/commits?per_page=100"),
                GitHubCommitsClient.commitsUri("a/b", 500), "GitHub sends at most 100 a page");
    }

    @Test
    void itNeverFollowsARedirect() {
        assertEquals(HttpClient.Redirect.NEVER, new GitHubCommitsClient(new AdviceProperties()).redirects());
    }

    @Test
    void itReadsGithubsListOfCommits() {
        List<AdviceGitHub.Commit> commits = GitHubCommitsClient.parse(AdviceFixture.fixtureJson());

        assertEquals(3, commits.size());
        AdviceGitHub.Commit first = commits.get(0);
        assertEquals("12a552bd5bf05e26d90da19a14937ade91b99dbb", first.sha());
        assertEquals("Split the login form into two steps (advice #1)", first.message());
        assertEquals("https://github.com/Open-Coding-Society/pages/commit/12a552bd5bf05e26d90da19a14937ade91b99dbb", first.url());
        assertEquals(Instant.parse("2026-12-16T18:30:00Z"), first.committedAt());
        assertNull(first.author(), "a commit without a GitHub account has no login");
    }

    @Test
    void theCitationsInAMessageAreItsAdviceNumbers() {
        assertEquals(List.of(1L, 12L), AdviceService.citedAdvice("Split the form (advice #1), see Advice #12 and advice#12"));
        assertEquals(List.of(), AdviceService.citedAdvice("nothing about advise #3 or #4 here"));
    }
}
