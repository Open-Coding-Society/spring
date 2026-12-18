package com.open.spring.mvc.github;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.person.Person;

import jakarta.servlet.http.HttpServletRequest;

/**
 * GET /api/github/repo/{groupId} - what GitHub says about a capstone team's repo, for the team's students, its
 * approved mentors and staff (GitHubTeamRepos): {groupId, repo, public, defaultBranch, description, homepage,
 * hasPages, languages (the top 3 by bytes), pushedAt, asOf, stale}. Refusals: 403 NOT_ON_THE_TEAM, 404
 * GITHUB_NO_REPO, 403 GITHUB_REPO_PRIVATE, 404 GITHUB_NOT_FOUND, 503 GITHUB_BUSY or GITHUB_UNREACHABLE with
 * Retry-After (and the last copy when there is one), 404 GITHUB_OFF.
 */
@RestController
@RequestMapping("/api/github")
public class GitHubRepoController {

    private static final int TOP_LANGUAGES = 3;
    // A homepage is linked only when it is a web address.
    private static final Pattern WEB_ADDRESS = Pattern.compile("https?://[^\\s\"<>]{1,500}", Pattern.CASE_INSENSITIVE);

    private final CallApiRestController calls;
    private final GitHubTeamRepos teams;
    private final GitHubReader reader;

    public GitHubRepoController(CallApiRestController calls, GitHubTeamRepos teams, GitHubReader reader) {
        this.calls = calls;
        this.teams = teams;
        this.reader = reader;
    }

    @GetMapping("/repo/{groupId:\\d+}")
    public Map<String, Object> repo(@PathVariable long groupId, Authentication authentication, HttpServletRequest request) {
        Person viewer = calls.signedIn(authentication, request);
        long team = teams.requireReader(viewer, groupId);
        if (!reader.on()) {
            throw new GitHubException(GitHubException.Code.OFF);
        }
        GitHubRepoRef ref = teams.forGroup(team).orElseThrow(() -> new GitHubException(GitHubException.Code.NO_REPO));
        GitHubAnswer<GitHubData.Repo> repo;
        try {
            repo = reader.repo(ref, Priority.ASKED);
        } catch (GitHubException refusal) {
            throw refusal.mapLastCopy(copy -> view(team, ref, (GitHubData.Repo) copy, topLanguages(ref), refusal.getAsOf(), true));
        }
        return view(team, ref, repo.value(), topLanguages(ref), repo.asOf(), false);
    }

    // The languages are a detail: when GitHub can't say, the last copy or none.
    @SuppressWarnings("unchecked")
    private List<String> topLanguages(GitHubRepoRef ref) {
        List<GitHubData.Language> languages;
        try {
            languages = reader.languages(ref, Priority.ASKED).value();
        } catch (GitHubException refusal) {
            languages = refusal.getLastCopy() instanceof List<?> copy ? (List<GitHubData.Language>) copy : List.of();
        }
        return languages.stream().limit(TOP_LANGUAGES).map(GitHubData.Language::name).toList();
    }

    private static Map<String, Object> view(long team, GitHubRepoRef ref, GitHubData.Repo repo, List<String> languages,
            Instant asOf, boolean stale) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("groupId", team);
        out.put("repo", repo.fullName() != null && GitHubRepoRef.isRepo(repo.fullName()) ? repo.fullName() : ref.toString());
        out.put("public", !repo.isPrivate());
        out.put("defaultBranch", repo.defaultBranch());
        out.put("description", repo.description());
        out.put("homepage", repo.homepage() != null && WEB_ADDRESS.matcher(repo.homepage()).matches() ? repo.homepage() : null);
        out.put("hasPages", repo.hasPages());
        out.put("languages", languages);
        out.put("pushedAt", repo.pushedAt() == null ? null : repo.pushedAt().toString());
        out.put("asOf", asOf == null ? null : asOf.toString());
        out.put("stale", stale);
        return out;
    }
}
