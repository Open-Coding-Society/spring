package com.open.spring.mvc.github.ship;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubData;
import com.open.spring.mvc.github.GitHubException;
import com.open.spring.mvc.github.GitHubRepoRef;
import com.open.spring.mvc.github.GitHubTeamRepos;
import com.open.spring.mvc.person.Person;

import jakarta.servlet.http.HttpServletRequest;

/**
 * GET /api/github/ready/{groupId} - is the team's repo ready for Night at the Museum? For the team's students, its
 * approved mentors and staff (GitHubTeamRepos.requireReader): {groupId, repo, passed, total, items: [{id, ok,
 * detail}], asOf, stale} (GitHubReadyChecklist). Read at ASKED priority, since a person waits for it. When GitHub
 * is busy or down the answer is the refusal with the team's last checklist as its copy. Refusals: 403
 * NOT_ON_THE_TEAM, 404 GITHUB_NO_REPO, 403 GITHUB_REPO_PRIVATE, 404 GITHUB_NOT_FOUND, 503 GITHUB_BUSY or
 * GITHUB_UNREACHABLE with Retry-After, 404 GITHUB_OFF.
 */
@RestController
@RequestMapping("/api/github")
public class GitHubReadyController {

    private static final int OPEN_PULLS_READ = 30;

    private final CallApiRestController calls;
    private final GitHubTeamRepos repos;
    private final ShowcaseGitHub github;
    private final CapstoneReadyProperties settings;
    private final Clock clock;
    // Each team's last checklist, for the copy a busy or unreachable answer carries: one entry per team.
    private final Map<Long, Map<String, Object>> last = new ConcurrentHashMap<>();

    @Autowired
    public GitHubReadyController(CallApiRestController calls, GitHubTeamRepos repos, ShowcaseGitHub github,
            CapstoneReadyProperties settings) {
        this(calls, repos, github, settings, Clock.systemUTC());
    }

    public GitHubReadyController(CallApiRestController calls, GitHubTeamRepos repos, ShowcaseGitHub github,
            CapstoneReadyProperties settings, Clock clock) {
        this.calls = calls;
        this.repos = repos;
        this.github = github;
        this.settings = settings;
        this.clock = clock;
    }

    @GetMapping("/ready/{groupId:\\d+}")
    public Map<String, Object> ready(@PathVariable long groupId, Authentication authentication, HttpServletRequest request) {
        Person viewer = calls.signedIn(authentication, request);
        long team = repos.requireReader(viewer, groupId);
        if (!github.on()) {
            throw new GitHubException(GitHubException.Code.OFF);
        }
        GitHubRepoRef ref = repos.forGroup(team).orElseThrow(() -> new GitHubException(GitHubException.Code.NO_REPO));
        try {
            GitHubData.Repo repo = github.repo(ref, Priority.ASKED).value();
            boolean readme = github.hasReadme(ref, Priority.ASKED).value();
            GitHubData.Checks checks = checksOn(ref, repo.defaultBranch());
            List<GitHubData.Pull> open = github.pulls(ref, "open", "created", OPEN_PULLS_READ, Priority.ASKED).value();
            Instant now = clock.instant();
            List<GitHubReadyChecklist.Item> items = GitHubReadyChecklist.check(repo, readme, checks, open, now,
                    settings.getStaleDays(), settings.getPrDays());
            Map<String, Object> view = view(team, ref, items, now);
            last.put(team, view);
            return view;
        } catch (GitHubException refusal) {
            Map<String, Object> copy = last.get(team);
            if (copy == null || refusal.getLastCopy() != null) {
                throw refusal;
            }
            Map<String, Object> stale = new LinkedHashMap<>(copy);
            stale.put("stale", true);
            throw refusal.withLastCopy(stale, Instant.parse((String) copy.get("asOf")));
        }
    }

    // A repo with no commits yet has nothing to check: GitHub's not-found is no checks at all.
    private GitHubData.Checks checksOn(GitHubRepoRef ref, String branch) {
        if (branch == null || branch.isBlank()) {
            return null;
        }
        try {
            return github.checks(ref, branch, Priority.ASKED).value();
        } catch (GitHubException refusal) {
            if (refusal.getCode() == GitHubException.Code.NOT_FOUND) {
                return null;
            }
            throw refusal;
        }
    }

    private static Map<String, Object> view(long team, GitHubRepoRef ref, List<GitHubReadyChecklist.Item> items, Instant now) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("groupId", team);
        view.put("repo", ref.toString());
        view.put("passed", items.stream().filter(GitHubReadyChecklist.Item::ok).count());
        view.put("total", items.size());
        view.put("items", items.stream().map(item -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", item.id());
            entry.put("ok", item.ok());
            entry.put("detail", item.detail());
            return entry;
        }).toList());
        view.put("asOf", now.toString());
        view.put("stale", false);
        return view;
    }
}
