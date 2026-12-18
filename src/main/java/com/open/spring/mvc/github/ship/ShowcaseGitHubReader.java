package com.open.spring.mvc.github.ship;

import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.github.GitHubAnswer;
import com.open.spring.mvc.github.GitHubBudget;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubData;
import com.open.spring.mvc.github.GitHubReader;
import com.open.spring.mvc.github.GitHubRepoRef;

/**
 * The showcase's reads, as the kit's GitHubReader makes them. The reader's commit list has no page yet, so
 * readsPages() is false and the timelapse reads its first page only (docs/github-showcase.md, "Pages").
 */
@Component
public class ShowcaseGitHubReader implements ShowcaseGitHub {

    private final GitHubReader reader;
    private final GitHubBudget budget;

    public ShowcaseGitHubReader(GitHubReader reader, GitHubBudget budget) {
        this.reader = reader;
        this.budget = budget;
    }

    @Override
    public boolean on() {
        return reader.on();
    }

    @Override
    public boolean live() {
        return reader.on() && budget.backgroundAllowed();
    }

    @Override
    public boolean readsPages() {
        return false;
    }

    @Override
    public GitHubAnswer<GitHubData.Repo> repo(GitHubRepoRef repo, Priority priority) {
        return reader.repo(repo, priority);
    }

    @Override
    public GitHubAnswer<List<GitHubData.Commit>> commits(GitHubRepoRef repo, String branch, Instant since, int perPage, int page,
            Priority priority) {
        if (page != 1) {
            throw new IllegalArgumentException("GitHubReader reads the first page of commits only");
        }
        return reader.commits(repo, branch, since, perPage, priority);
    }

    @Override
    public GitHubAnswer<List<GitHubData.Pull>> pulls(GitHubRepoRef repo, String state, String sort, int perPage,
            Priority priority) {
        return reader.pulls(repo, state, sort, perPage, priority);
    }

    @Override
    public GitHubAnswer<GitHubData.Checks> checks(GitHubRepoRef repo, String ref, Priority priority) {
        return reader.checkRuns(repo, ref, priority);
    }

    @Override
    public GitHubAnswer<Boolean> hasReadme(GitHubRepoRef repo, Priority priority) {
        return reader.hasReadme(repo, priority);
    }
}
