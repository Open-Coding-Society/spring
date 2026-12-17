package com.open.spring.mvc.capstone.advice;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Reads a public repo's latest commits from GitHub's REST API, and nowhere else: every request goes to
 * https://api.github.com (or, in a test setup, a stub on this machine named by calls.advice.github-api), redirects
 * are never followed (a moved repo answers 301, which counts as unusable), and the token is sent only when
 * calls.advice.github-token is set (held blank).
 */
@Component
public class GitHubCommitsClient implements AdviceGitHub {

    static final String API = "https://api.github.com";
    /** owner/name as GitHub allows them; nothing else reaches a URL. */
    static final Pattern REPO = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})/[A-Za-z0-9._-]{1,100}");

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient http;
    private final AdviceProperties properties;

    public GitHubCommitsClient(AdviceProperties properties) {
        this.properties = properties;
        this.http = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    HttpClient.Redirect redirects() {
        return http.followRedirects();
    }

    /** Whether this is an owner/name GitHub could have. */
    static boolean isRepo(String repo) {
        if (repo == null || !REPO.matcher(repo).matches()) {
            return false;
        }
        String name = repo.substring(repo.indexOf('/') + 1);
        return !name.equals(".") && !name.contains("..");
    }

    static URI commitsUri(String repo, int max) {
        return commitsUri(API, repo, max);
    }

    /** The list-commits address under an API base that AdviceProperties has already checked. */
    static URI commitsUri(String api, String repo, int max) {
        if (!isRepo(repo)) {
            throw new IllegalArgumentException("not an owner/name repo");
        }
        return URI.create(api + "/repos/" + repo + "/commits?per_page=" + Math.min(100, Math.max(1, max)));
    }

    @Override
    public List<Commit> latestCommits(String repo, int max) {
        String api = properties.getGithubApi() == null ? API : properties.getGithubApi();
        HttpRequest.Builder request = HttpRequest.newBuilder(commitsUri(api, repo, max))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "ocs-advice-receipts")
                .GET();
        String token = properties.getGithubToken();
        if (token != null && !token.isBlank()) {
            request.header("Authorization", "Bearer " + token.trim());
        }
        HttpResponse<String> response;
        try {
            response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new Unreachable(e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unreachable("interrupted");
        }
        int status = response.statusCode();
        if (status == 200) {
            return parse(response.body());
        }
        if (status == 404) {
            throw new NotFound();
        }
        boolean outOfRequests = "0".equals(response.headers().firstValue("x-ratelimit-remaining").orElse(null));
        if (status == 429 || (status == 403 && outOfRequests)) {
            throw new Limited(retryAfter(response));
        }
        throw new Unreachable("GitHub answered " + status);
    }

    // GitHub says when to try again in Retry-After or in x-ratelimit-reset (epoch seconds); a minute at least.
    private static int retryAfter(HttpResponse<String> response) {
        try {
            String after = response.headers().firstValue("retry-after").orElse(null);
            if (after != null) {
                return Math.max(60, Integer.parseInt(after.trim()));
            }
            String reset = response.headers().firstValue("x-ratelimit-reset").orElse(null);
            if (reset != null) {
                return (int) Math.max(60, Long.parseLong(reset.trim()) - Instant.now().getEpochSecond());
            }
        } catch (NumberFormatException e) {
            // fall through to the hour GitHub's window lasts
        }
        return 3600;
    }

    /** GitHub's list-commits answer as commits; one whose page is not on github.com has no url. */
    static List<Commit> parse(String body) {
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (IOException e) {
            throw new Unreachable("GitHub's answer was not JSON");
        }
        List<Commit> commits = new ArrayList<>();
        if (root == null || !root.isArray()) {
            return commits;
        }
        for (JsonNode item : root) {
            String sha = item.path("sha").asText("");
            if (!sha.matches("[0-9a-f]{7,40}")) {
                continue;
            }
            String url = item.path("html_url").asText("");
            JsonNode author = item.path("author");
            String date = item.path("commit").path("author").path("date").asText(null);
            Instant committedAt = null;
            try {
                committedAt = date == null ? null : Instant.parse(date);
            } catch (RuntimeException e) {
                committedAt = null;
            }
            commits.add(new Commit(sha, url.startsWith("https://github.com/") ? url : null,
                    item.path("commit").path("message").asText(""),
                    author.isObject() ? author.path("login").asText(null) : null, committedAt));
        }
        return commits;
    }
}
