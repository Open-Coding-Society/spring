package com.open.spring.mvc.capstone.advice;

import java.util.Map;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Advice receipts (AdviceService), signed-in routes behind the calls page check:
 * <ul>
 * <li>GET /api/advice?groupId= - a team's advice and receipts (its members, its mentors, staff);</li>
 * <li>PUT /api/advice/me/opt-in {optIn} - a mentor turns their advice receipts on or off;</li>
 * <li>POST /api/advice {groupId, text} - an opted-in mentor advises a team they mentor;</li>
 * <li>PUT /api/advice/repo {groupId, repo} - the team's students or staff name its public owner/name repo;</li>
 * <li>POST /api/advice/refresh {groupId} - link commits that cite "advice #id" (503 with Retry-After when capped);</li>
 * <li>POST /api/advice/{id}/receipt {url} - a team student links a github.com commit by hand.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/advice")
public class AdviceApiRestController {

    public record OptInBody(Boolean optIn) {}

    public record AdviceBody(Long groupId, String text) {}

    public record RepoBody(Long groupId, String repo) {}

    public record GroupBody(Long groupId) {}

    public record ReceiptBody(String url) {}

    private final CallApiRestController calls;
    private final AdviceService advice;

    public AdviceApiRestController(CallApiRestController calls, AdviceService advice) {
        this.calls = calls;
        this.advice = advice;
    }

    @GetMapping
    public Map<String, Object> read(@RequestParam(required = false) Long groupId, Authentication authentication,
            HttpServletRequest request) {
        return advice.read(calls.signedIn(authentication, request), groupId);
    }

    @PutMapping("/me/opt-in")
    public Map<String, Object> optIn(@RequestBody(required = false) OptInBody body, Authentication authentication,
            HttpServletRequest request) {
        return advice.optIn(calls.signedIn(authentication, request), body == null ? null : body.optIn());
    }

    @PostMapping
    public Map<String, Object> add(@RequestBody(required = false) AdviceBody body, Authentication authentication,
            HttpServletRequest request) {
        return advice.add(calls.signedIn(authentication, request), body == null ? null : body.groupId(),
                body == null ? null : body.text());
    }

    @PutMapping("/repo")
    public Map<String, Object> repo(@RequestBody(required = false) RepoBody body, Authentication authentication,
            HttpServletRequest request) {
        return advice.setRepo(calls.signedIn(authentication, request), body == null ? null : body.groupId(),
                body == null ? null : body.repo());
    }

    @PostMapping("/refresh")
    public Map<String, Object> refresh(@RequestBody(required = false) GroupBody body, Authentication authentication,
            HttpServletRequest request) {
        return advice.refresh(calls.signedIn(authentication, request), body == null ? null : body.groupId());
    }

    @PostMapping("/{id:\\d+}/receipt")
    public Map<String, Object> receipt(@PathVariable long id, @RequestBody(required = false) ReceiptBody body,
            Authentication authentication, HttpServletRequest request) {
        return advice.receipt(calls.signedIn(authentication, request), id, body == null ? null : body.url());
    }
}
