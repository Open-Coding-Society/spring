package com.open.spring.mvc.calls.code;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/** GET /api/github/file?call=&url=: a file a person in the call linked, pinned to its commit (CallCodeLinks). */
@RestController
public class GitHubFileController {

    private final CallApiRestController calls;
    private final CallCodeLinks links;

    public GitHubFileController(CallApiRestController calls, CallCodeLinks links) {
        this.calls = calls;
        this.links = links;
    }

    @GetMapping("/api/github/file")
    public CallCodeLinks.CodeFile file(@RequestParam long call, @RequestParam String url, Authentication authentication,
            HttpServletRequest request) {
        return links.read(calls.signedIn(authentication, request), call, url);
    }
}
