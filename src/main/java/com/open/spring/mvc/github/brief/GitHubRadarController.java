package com.open.spring.mvc.github.brief;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.github.GitHubBudget.Priority;

import jakarta.servlet.http.HttpServletRequest;

/**
 * GET /api/github/radar[?background=true] - the mentor lounge's Waiting on you, for mentors and staff (GitHubRadar).
 * The lounge asks once when it opens (a person's read) and then with background=true at most every
 * calls.github.radar-minutes, which GitHub's budget answers only while background reads may run. Refusals: 403
 * NOT_A_MENTOR, 404 GITHUB_OFF.
 */
@RestController
@RequestMapping("/api/github")
public class GitHubRadarController {

    private final CallApiRestController calls;
    private final GitHubRadar radar;

    public GitHubRadarController(CallApiRestController calls, GitHubRadar radar) {
        this.calls = calls;
        this.radar = radar;
    }

    @GetMapping("/radar")
    public GitHubRadar.Radar radar(@RequestParam(defaultValue = "false") boolean background, Authentication authentication,
            HttpServletRequest request) {
        return radar.read(calls.signedIn(authentication, request), background ? Priority.BACKGROUND : Priority.ASKED);
    }
}
