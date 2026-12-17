package com.open.spring.mvc.calls.stage;

import java.util.List;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/**
 * A call's run of show. Member routes (data/permissions.json); CallStageService checks the moderator and
 * the room on each request, and the calls controller checks the switch and the page first.
 */
@RestController
@RequestMapping("/api/calls/{id:\\d+}/stage")
public class CallStageApiRestController {

    private final CallApiRestController calls;
    private final CallStageService stage;

    public CallStageApiRestController(CallApiRestController calls, CallStageService stage) {
        this.calls = calls;
        this.stage = stage;
    }

    /** GET /api/calls/{id}/stage: {canRun, stage} for anyone allowed in the room; 403 NOT_A_MEMBER otherwise. */
    @GetMapping
    public CallStageService.Answer get(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return stage.view(calls.signedIn(authentication, request), id);
    }

    /**
     * PUT /api/calls/{id}/stage/lineup [{id?, label, identity, minutes, topic}]: the new lineup, 200
     * {canRun, stage}; 403 NOT_A_MODERATOR, 400 LINEUP_TOO_LONG or invalid_body.
     */
    @PutMapping("/lineup")
    public CallStageService.Answer lineup(@PathVariable long id, @RequestBody List<CallStageService.EntryRequest> body,
            Authentication authentication, HttpServletRequest request) {
        return stage.lineup(calls.signedIn(authentication, request), id, body);
    }

    /**
     * POST /api/calls/{id}/stage/{start|next|previous|blank|clear}: 200 {canRun, stage}; 403
     * NOT_A_MODERATOR, 409 NOT_ON_STAGE, 404 UNKNOWN_ACTION.
     */
    @PostMapping("/{action:[a-z]{1,16}}")
    public CallStageService.Answer act(@PathVariable long id, @PathVariable String action,
            Authentication authentication, HttpServletRequest request) {
        return stage.act(calls.signedIn(authentication, request), id, action);
    }
}
