package com.open.spring.mvc.capstone.advice;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.github.GitHubAnswer;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubData;
import com.open.spring.mvc.github.GitHubException;
import com.open.spring.mvc.github.GitHubReader;
import com.open.spring.mvc.github.GitHubRepoRef;

/**
 * Reads a public repo's latest commits through the server's one GitHubReader, as a person asking (a refresh is
 * pressed): its cache (calls.github.cache-minutes), its hourly budget (calls.github.per-hour-without-token without
 * the school's token) and its rules (GitHub's API only, redirects never followed, github.api.token only when set).
 */
@Component
public class GitHubCommitsClient implements AdviceGitHub {

    private static final Pattern SHA = Pattern.compile("[0-9a-f]{7,40}");

    private final GitHubReader reader;

    public GitHubCommitsClient(GitHubReader reader) {
        this.reader = reader;
    }

    @Override
    public Latest latestCommits(String repo, int max) {
        if (!GitHubRepoRef.isRepo(repo)) {
            throw new NotFound();
        }
        GitHubAnswer<List<GitHubData.Commit>> answer;
        try {
            answer = reader.commits(GitHubRepoRef.parse(repo), null, null, max, Priority.ASKED);
        } catch (GitHubException refusal) {
            throw advicesOwn(refusal);
        }
        List<Commit> commits = answer.value().stream().map(GitHubCommitsClient::receipt).filter(Objects::nonNull).toList();
        return new Latest(commits, answer.cached());
    }

    private static RuntimeException advicesOwn(GitHubException refusal) {
        return switch (refusal.getCode()) {
            case BUSY -> new Limited(refusal.getRetryAfterSeconds() == null ? 3600 : refusal.getRetryAfterSeconds());
            case NOT_FOUND, REPO_PRIVATE, NO_REPO, LINK_NOT_ALLOWED -> new NotFound();
            case OFF -> new Off();
            case UNREACHABLE, TOO_LARGE -> new Unreachable(refusal.getCode().reason());
        };
    }

    // A commit as a receipt keeps it: a real sha, and a link only when it is a github.com page.
    private static Commit receipt(GitHubData.Commit commit) {
        if (commit.sha() == null || !SHA.matcher(commit.sha()).matches()) {
            return null;
        }
        String url = commit.url() != null && commit.url().startsWith("https://github.com/") ? commit.url() : null;
        return new Commit(commit.sha(), url, commit.message() == null ? "" : commit.message(), commit.author(),
                commit.committedAt());
    }
}
