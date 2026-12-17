package com.open.spring.mvc.capstone.advice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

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

    @Test
    void aTestSetupMayPointItAtAStubOnThisMachineAndNowhereElse() {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        AdviceProperties properties = new AdviceProperties();
        assertEquals("https://api.github.com", properties.getGithubApi(), "GitHub itself unless a test setup says otherwise");
        for (String allowed : List.of("https://api.github.com", "http://127.0.0.1:8650", "http://localhost:49152")) {
            properties.setGithubApi(allowed);
            assertTrue(validator.validate(properties).isEmpty(), allowed);
        }
        for (String refused : List.of("https://evil.example", "http://10.0.0.5:8080", "http://127.0.0.1", "https://api.github.com.evil.example",
                "http://127.0.0.1:8650/x", "file:///etc/passwd", "")) {
            properties.setGithubApi(refused);
            assertFalse(validator.validate(properties).isEmpty(), refused);
        }
        assertEquals(URI.create("http://127.0.0.1:8650/repos/a/b/commits?per_page=50"),
                GitHubCommitsClient.commitsUri("http://127.0.0.1:8650", "a/b", 50));
    }

    @Test
    void itReadsTheFixtureFromAStubOnThisMachine() throws Exception {
        HttpServer stub = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        AtomicReference<String> asked = new AtomicReference<>();
        stub.createContext("/", exchange -> {
            asked.set(exchange.getRequestURI().toString());
            byte[] body = AdviceFixture.fixtureJson().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        stub.start();
        try {
            AdviceProperties properties = new AdviceProperties();
            properties.setGithubApi("http://127.0.0.1:" + stub.getAddress().getPort());
            List<AdviceGitHub.Commit> commits = new GitHubCommitsClient(properties).latestCommits("Open-Coding-Society/pages", 50);

            assertEquals("/repos/Open-Coding-Society/pages/commits?per_page=50", asked.get());
            assertEquals(3, commits.size());
            assertEquals("Split the login form into two steps (advice #1)", commits.get(0).message());
        } finally {
            stub.stop(0);
        }
    }
}
