package com.open.spring.mvc.capstone.matching;

import java.util.List;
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
 * Match night (MatchingService), signed-in routes behind the calls page check:
 * <ul>
 * <li>GET /api/matching/{event}/candidates - the teams and mentors to rank;</li>
 * <li>PUT and GET /api/matching/{event}/sheet - a mentor's ranking of teams, a team's ranking of mentors;</li>
 * <li>GET /api/matching/{event}/proposal - staff: the stable match and what was confirmed;</li>
 * <li>POST /api/matching/{event}/confirm {pairs: [{project, mentorUid}]} - staff: approve the pairs.</li>
 * </ul>
 * Refusals: 400 BAD_EVENT, TOO_MANY_RANKED, DUPLICATE_RANKING, UNKNOWN_TEAM, UNKNOWN_MENTOR, PROJECT_REQUIRED or
 * NO_PAIRS; 403 NOT_A_PARTICIPANT, NOT_ON_THE_TEAM or NOT_STAFF.
 */
@RestController
@RequestMapping("/api/matching")
public class MatchingApiRestController {

    public record SheetBody(String project, List<String> ranking) {}

    public record ConfirmBody(List<MatchingService.PairBody> pairs) {}

    private final CallApiRestController calls;
    private final MatchingService matching;

    public MatchingApiRestController(CallApiRestController calls, MatchingService matching) {
        this.calls = calls;
        this.matching = matching;
    }

    @GetMapping("/{event}/candidates")
    public Map<String, Object> candidates(@PathVariable String event, Authentication authentication, HttpServletRequest request) {
        calls.signedIn(authentication, request);
        return matching.candidates(event);
    }

    @PutMapping("/{event}/sheet")
    public Map<String, Object> saveSheet(@PathVariable String event, @RequestBody(required = false) SheetBody body,
            Authentication authentication, HttpServletRequest request) {
        return matching.saveSheet(calls.signedIn(authentication, request), event, body == null ? null : body.project(),
                body == null ? null : body.ranking());
    }

    @GetMapping("/{event}/sheet")
    public Map<String, Object> sheet(@PathVariable String event, @RequestParam(required = false) String project,
            Authentication authentication, HttpServletRequest request) {
        return matching.sheet(calls.signedIn(authentication, request), event, project);
    }

    @GetMapping("/{event}/proposal")
    public Map<String, Object> proposal(@PathVariable String event, Authentication authentication, HttpServletRequest request) {
        return matching.proposal(calls.signedIn(authentication, request), event);
    }

    @PostMapping("/{event}/confirm")
    public Map<String, Object> confirm(@PathVariable String event, @RequestBody(required = false) ConfirmBody body,
            Authentication authentication, HttpServletRequest request) {
        return matching.confirm(calls.signedIn(authentication, request), event, body == null ? null : body.pairs());
    }
}
