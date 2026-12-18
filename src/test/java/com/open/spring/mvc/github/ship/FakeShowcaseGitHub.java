package com.open.spring.mvc.github.ship;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.open.spring.mvc.github.GitHubAnswer;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubData;
import com.open.spring.mvc.github.GitHubException;
import com.open.spring.mvc.github.GitHubRepoRef;

/**
 * A team's repo as GitHub would answer about it, kept in lists a test changes between ticks: commits newest
 * first, pull requests in any state, check runs by commit. Every read is noted with its priority, and a test
 * can make every read refuse (GitHub's limit used up, or GitHub down).
 */
final class FakeShowcaseGitHub implements ShowcaseGitHub {

    static final String URL = "https://github.com/ocs-demo/comm-and-cap";

    boolean on = true;
    boolean live = true;
    boolean pages = true;
    boolean readme = true;
    GitHubData.Repo repo = repo("Team site and planner for OCS Comm and Cap", "https://ocs-demo.github.io/comm-and-cap/", true,
            Instant.parse("2026-12-16T21:39:58Z"));
    final List<GitHubData.Commit> commits = new ArrayList<>();
    final List<GitHubData.Pull> pulls = new ArrayList<>();
    final Map<String, GitHubData.Checks> checks = new HashMap<>();
    final List<String> asked = new ArrayList<>();
    final List<Priority> priorities = new ArrayList<>();
    GitHubException refuse;
    Instant now = Instant.parse("2026-12-16T20:00:00Z");

    static GitHubData.Repo repo(String description, String homepage, boolean hasPages, Instant pushedAt) {
        return new GitHubData.Repo("ocs-demo/comm-and-cap", false, "main", description, homepage, hasPages, pushedAt, URL);
    }

    static GitHubData.Commit commit(String sha, String message, Instant at) {
        return new GitHubData.Commit(sha, message, "a-student-login", at, URL + "/commit/" + sha, null, null, List.of());
    }

    static GitHubData.Pull merged(int number, String title, Instant mergedAt) {
        return new GitHubData.Pull(number, title, "closed", false, true, "a-student-login", mergedAt.minusSeconds(86400),
                mergedAt, mergedAt, mergedAt, "head" + number, "branch-" + number, "main", URL + "/pull/" + number, List.of(),
                null, null, null, null);
    }

    static GitHubData.Pull closedUnmerged(int number, String title, Instant closedAt) {
        return new GitHubData.Pull(number, title, "closed", false, false, "a-student-login", closedAt.minusSeconds(86400),
                closedAt, closedAt, null, "head" + number, "branch-" + number, "main", URL + "/pull/" + number, List.of(),
                null, null, null, null);
    }

    static GitHubData.Pull open(int number, String title, Instant createdAt) {
        return new GitHubData.Pull(number, title, "open", false, false, "a-student-login", createdAt, createdAt, null, null,
                "head" + number, "branch-" + number, "main", URL + "/pull/" + number, List.of(), null, null, null, null);
    }

    static GitHubData.Checks checks(String... conclusions) {
        List<GitHubData.CheckRun> runs = new ArrayList<>();
        for (int i = 0; i < conclusions.length; i++) {
            String conclusion = conclusions[i];
            runs.add(new GitHubData.CheckRun("check-" + (i + 1), conclusion == null ? "in_progress" : "completed", conclusion,
                    URL + "/runs/" + (i + 1)));
        }
        return new GitHubData.Checks(runs.size(), runs);
    }

    /** Pushes a commit on top of the default branch, as the newest. */
    void push(String sha, String message, Instant at) {
        commits.add(0, commit(sha, message, at));
    }

    String head() {
        return commits.isEmpty() ? null : commits.get(0).sha();
    }

    long count(String read) {
        return asked.stream().filter(read::equals).count();
    }

    private <T> GitHubAnswer<T> answer(String read, Priority priority, T value) {
        asked.add(read);
        priorities.add(priority);
        if (refuse != null) {
            throw refuse;
        }
        return new GitHubAnswer<>(value, now, false);
    }

    @Override
    public boolean on() {
        return on;
    }

    @Override
    public boolean live() {
        return on && live;
    }

    @Override
    public boolean readsPages() {
        return pages;
    }

    @Override
    public GitHubAnswer<GitHubData.Repo> repo(GitHubRepoRef ref, Priority priority) {
        return answer("repo", priority, repo);
    }

    @Override
    public GitHubAnswer<List<GitHubData.Commit>> commits(GitHubRepoRef ref, String branch, Instant since, int perPage, int page,
            Priority priority) {
        List<GitHubData.Commit> after = commits.stream()
                .filter(commit -> since == null || !commit.committedAt().isBefore(since)).toList();
        int from = Math.min(after.size(), (page - 1) * perPage);
        int to = Math.min(after.size(), from + perPage);
        return answer("commits:" + page, priority, List.copyOf(after.subList(from, to)));
    }

    @Override
    public GitHubAnswer<List<GitHubData.Pull>> pulls(GitHubRepoRef ref, String state, String sort, int perPage,
            Priority priority) {
        Comparator<GitHubData.Pull> newest = "created".equals(sort)
                ? Comparator.comparing(GitHubData.Pull::createdAt).reversed()
                : Comparator.comparing(GitHubData.Pull::updatedAt).reversed();
        List<GitHubData.Pull> shown = pulls.stream().filter(pull -> state.equals("all") || pull.state().equals(state))
                .sorted(newest).limit(perPage).toList();
        return answer("pulls:" + state, priority, shown);
    }

    @Override
    public GitHubAnswer<GitHubData.Checks> checks(GitHubRepoRef ref, String sha, Priority priority) {
        return answer("checks:" + sha, priority, checks.getOrDefault(sha, new GitHubData.Checks(0, List.of())));
    }

    @Override
    public GitHubAnswer<Boolean> hasReadme(GitHubRepoRef ref, Priority priority) {
        return answer("readme", priority, readme);
    }
}
