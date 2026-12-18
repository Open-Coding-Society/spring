package com.open.spring.mvc.calls.code;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/** GET /api/github/pull?call=&url=: a pull request a person in the call wants to walk through (CallPullReads). */
@RestController
public class GitHubPullController {

    private final CallApiRestController calls;
    private final CallPullReads pulls;

    public GitHubPullController(CallApiRestController calls, CallPullReads pulls) {
        this.calls = calls;
        this.pulls = pulls;
    }

    @GetMapping("/api/github/pull")
    public CallPullReads.PullView pull(@RequestParam long call, @RequestParam String url, Authentication authentication,
            HttpServletRequest request) {
        return pulls.read(calls.signedIn(authentication, request), call, url);
    }
}
