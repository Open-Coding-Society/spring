package com.open.spring.mvc.calls.helpline;

import java.util.Map;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The help line (HelpLineService), signed-in routes behind the calls page check:
 * <ul>
 * <li>GET /api/calls/help-line/queue?course= - teams waiting, by ticket and team name; a mentor's open visits;</li>
 * <li>POST /api/calls/help-line/requests/{id}/team {groupId} - the request's student puts it on their team's line;</li>
 * <li>POST /api/calls/help-line/requests/{id}/visit - the team's mentor answers it.</li>
 * </ul>
 * Refusals: 403 NOT_A_STUDENT, NOT_YOUR_REQUEST, NOT_ON_THE_TEAM, NOT_A_MENTOR or NOT_YOUR_TEAM; 404
 * REQUEST_NOT_FOUND, GROUP_NOT_FOUND or NOT_A_TEAM_REQUEST; 409 NOT_WAITING, ALREADY_LINKED, ALREADY_VISITED or
 * TOO_MANY_VISITS; 400 BAD_COURSE, GROUP_REQUIRED or NOT_A_TEAM.
 */
@RestController
@RequestMapping("/api/calls/help-line")
public class HelpLineApiRestController {

    /** The team a student picks. */
    public record TeamBody(Long groupId) {}

    private final CallApiRestController calls;
    private final HelpLineService line;

    public HelpLineApiRestController(CallApiRestController calls, HelpLineService line) {
        this.calls = calls;
        this.line = line;
    }

    @GetMapping("/queue")
    public Map<String, Object> queue(@RequestParam(required = false) String course, Authentication authentication,
            HttpServletRequest request) {
        return line.queue(calls.signedIn(authentication, request), course);
    }

    @PostMapping("/requests/{id}/team")
    public Map<String, Object> team(@PathVariable String id, @RequestBody(required = false) TeamBody body,
            Authentication authentication, HttpServletRequest request) {
        return line.linkTeam(calls.signedIn(authentication, request), id, body == null ? null : body.groupId());
    }

    @PostMapping("/requests/{id}/visit")
    public Map<String, Object> visit(@PathVariable String id, Authentication authentication, HttpServletRequest request) {
        return line.visit(calls.signedIn(authentication, request), id);
    }
}
