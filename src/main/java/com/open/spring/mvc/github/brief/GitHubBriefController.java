package com.open.spring.mvc.github.brief;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubException;
import com.open.spring.mvc.github.GitHubReader;
import com.open.spring.mvc.github.GitHubRepoRef;
import com.open.spring.mvc.github.GitHubTeamRepos;
import com.open.spring.mvc.person.Person;

import jakarta.servlet.http.HttpServletRequest;

/**
 * GET /api/github/brief/{groupId}?since=<ISO instant> - what a capstone team did on GitHub since a time (by default
 * the end of its last call), for the team's students, its approved mentors and staff (GitHubTeamRepos): the brief
 * GitHubBriefBuilder makes. Refusals: 400 BAD_SINCE, 403 NOT_ON_THE_TEAM, 404 GITHUB_NO_REPO, 403
 * GITHUB_REPO_PRIVATE, 404 GITHUB_NOT_FOUND, 503 GITHUB_BUSY or GITHUB_UNREACHABLE with Retry-After (and the last
 * brief when the reader kept copies), 404 GITHUB_OFF.
 */
@RestController
@RequestMapping("/api/github")
public class GitHubBriefController {

    private final CallApiRestController calls;
    private final GitHubTeamRepos teams;
    private final GitHubReader reader;
    private final GitHubBriefBuilder briefs;
    private final LastCallEnd lastCall;

    public GitHubBriefController(CallApiRestController calls, GitHubTeamRepos teams, GitHubReader reader,
            GitHubBriefBuilder briefs, LastCallEnd lastCall) {
        this.calls = calls;
        this.teams = teams;
        this.reader = reader;
        this.briefs = briefs;
        this.lastCall = lastCall;
    }

    @GetMapping("/brief/{groupId:\\d+}")
    public GitHubBriefBuilder.Brief brief(@PathVariable long groupId, @RequestParam(required = false) String since,
            Authentication authentication, HttpServletRequest request) {
        Person viewer = calls.signedIn(authentication, request);
        long team = teams.requireReader(viewer, groupId);
        Instant asked = parse(since);
        if (!reader.on()) {
            throw new GitHubException(GitHubException.Code.OFF);
        }
        GitHubRepoRef ref = teams.forGroup(team).orElseThrow(() -> new GitHubException(GitHubException.Code.NO_REPO));
        Instant from = briefs.since(asked, asked == null ? lastCall.of(team) : Optional.empty());
        return briefs.build(team, ref, from, Priority.ASKED);
    }

    private static Instant parse(String since) {
        if (since == null || since.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(since.trim());
        } catch (DateTimeParseException e) {
            throw new CallException(HttpStatus.BAD_REQUEST, "BAD_SINCE");
        }
    }
}
