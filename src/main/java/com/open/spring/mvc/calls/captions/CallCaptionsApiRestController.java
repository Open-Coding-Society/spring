package com.open.spring.mvc.calls.captions;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallTokenService;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Captions. POST /api/calls/{id}/captions is a signed-in route whose handler checks the moderator. The
 * bot's two routes are key routes (CallCaptionsKeyRoute): the key filter lets the bot's key through as
 * ROLE_CALL_CAPTIONS, and each handler checks the key again before answering.
 */
@RestController
public class CallCaptionsApiRestController {

    /** POST /api/calls/captions/pass. */
    public record PassRequest(Long callId) {
    }

    private final CallApiRestController calls;
    private final CallCaptionsService captions;
    private final CallCaptionsKeyRoute key;

    public CallCaptionsApiRestController(CallApiRestController calls, CallCaptionsService captions,
            CallCaptionsKeyRoute key) {
        this.calls = calls;
        this.captions = captions;
        this.key = key;
    }

    /** GET /api/calls/{id}/captions: {on, language, tv} for anyone who may join, so the lobby can say so before Join. */
    @GetMapping("/api/calls/{id:\\d+}/captions")
    public CallCaptionsService.View read(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return captions.read(calls.signedIn(authentication, request), id);
    }

    /** POST /api/calls/{id}/captions {on, language, tv}: 200 {on, language, tv}; moderators in the call. */
    @PostMapping("/api/calls/{id:\\d+}/captions")
    public CallCaptionsService.View turn(@PathVariable long id, @RequestBody(required = false) CallCaptionsService.Request body,
            Authentication authentication, HttpServletRequest request) {
        return captions.turn(calls.signedIn(authentication, request), id, body);
    }

    /** GET /api/calls/captions/rooms (the bot's key): [{callId, language}] for live calls with captions on. */
    @GetMapping(CallCaptionsKeyRoute.ROOMS)
    public List<CallCaptionsService.Room> rooms(
            @RequestHeader(value = CallCaptionsKeyRoute.HEADER, required = false) String botKey) {
        checkBot(botKey);
        return captions.roomsForBot();
    }

    /** POST /api/calls/captions/pass {callId} (the bot's key): a pass that may only send captions. */
    @PostMapping(CallCaptionsKeyRoute.PASS)
    public CallTokenService.JoinToken pass(@RequestHeader(value = CallCaptionsKeyRoute.HEADER, required = false) String botKey,
            @RequestBody(required = false) PassRequest body) {
        checkBot(botKey);
        if (body == null || body.callId() == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        return captions.passFor(body.callId());
    }

    private void checkBot(String botKey) {
        if (key.disabledReason().isPresent()) {
            throw new CallException(HttpStatus.NOT_FOUND, key.disabledReason().get());
        }
        if (!key.valid(botKey)) {
            throw new CallException(HttpStatus.UNAUTHORIZED, key.refusedReason());
        }
    }
}
