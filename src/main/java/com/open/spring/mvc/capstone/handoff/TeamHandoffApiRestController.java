package com.open.spring.mvc.capstone.handoff;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.capstone.handoff.TeamHandoffService.HandoffRequest;

import jakarta.servlet.http.HttpServletRequest;

/**
 * /api/capstone/handoff, a capstone team's handoff and reflections (docs/team-handoff.md). Every route is the calls
 * API's: an OCS page's request (Origin, X-Origin: client, JSON on writes), signed in, and 404 calls_disabled while
 * calls are off.
 */
@RestController
@RequestMapping("/api/capstone/handoff")
public class TeamHandoffApiRestController {

    /** POST inherit body: the team taking the project on, or null to unlink. */
    public record InheritRequest(Long toGroupId) {}

    /** POST reflection body: the person's words, up to 2000 characters. */
    public record ReflectionRequest(String text) {}

    private final CallApiRestController calls;
    private final TeamHandoffService handoffs;

    public TeamHandoffApiRestController(CallApiRestController calls, TeamHandoffService handoffs) {
        this.calls = calls;
        this.handoffs = handoffs;
    }

    @GetMapping("/{groupId:\\d+}")
    public ResponseEntity<Map<String, Object>> read(@PathVariable long groupId, Authentication authentication,
            HttpServletRequest request) {
        return ResponseEntity.ok(handoffs.read(calls.signedIn(authentication, request), groupId));
    }

    @PutMapping("/{groupId:\\d+}")
    public ResponseEntity<Map<String, Object>> save(@PathVariable long groupId, @RequestBody HandoffRequest body,
            Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(handoffs.save(calls.signedIn(authentication, request), groupId, body));
    }

    @PostMapping("/{groupId:\\d+}/inherit")
    public ResponseEntity<Map<String, Object>> inherit(@PathVariable long groupId, @RequestBody InheritRequest body,
            Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(handoffs.inherit(calls.signedIn(authentication, request), groupId, body.toGroupId()));
    }

    @PostMapping("/{groupId:\\d+}/reflection")
    public ResponseEntity<Map<String, Object>> reflect(@PathVariable long groupId, @RequestBody ReflectionRequest body,
            Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(handoffs.reflect(calls.signedIn(authentication, request), groupId, body.text()));
    }
}
