package com.open.spring.mvc.github.ship;

import java.time.Instant;
import java.util.List;

import com.open.spring.mvc.github.GitHubAnswer;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubData;
import com.open.spring.mvc.github.GitHubRepoRef;

/**
 * The reads the showcase needs from GitHub, all through the kit's GitHubReader (ShowcaseGitHubReader), so its
 * cache, ETags and hourly budget apply. A test stands in a scripted repo.
 */
public interface ShowcaseGitHub {

    /** Whether GitHub may be asked at all (calls.github.enabled and a GitHub the reader may ask). */
    boolean on();

    /** Whether reads nobody waits for may run too (the pages' githubLive): ship moments and the TV's timelapse. */
    boolean live();

    /** Whether commits() reads pages after the first; until then the timelapse counts one page and says so. */
    boolean readsPages();

    GitHubAnswer<GitHubData.Repo> repo(GitHubRepoRef repo, Priority priority);

    /** A branch's commits (the default branch when null), since a time when given, newest first, page from 1. */
    GitHubAnswer<List<GitHubData.Commit>> commits(GitHubRepoRef repo, String branch, Instant since, int perPage, int page,
            Priority priority);

    /** Pull requests in a state (open, closed, all), sorted by created or updated, newest first. */
    GitHubAnswer<List<GitHubData.Pull>> pulls(GitHubRepoRef repo, String state, String sort, int perPage, Priority priority);

    /** The check runs on a commit, branch or tag. */
    GitHubAnswer<GitHubData.Checks> checks(GitHubRepoRef repo, String ref, Priority priority);

    GitHubAnswer<Boolean> hasReadme(GitHubRepoRef repo, Priority priority);
}
