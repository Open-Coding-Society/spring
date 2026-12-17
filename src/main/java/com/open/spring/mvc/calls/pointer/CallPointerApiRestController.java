package com.open.spring.mvc.calls.pointer;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/** Mute and unmute everyone's pointer in a call. Member routes; the handler checks the moderator. */
@RestController
@RequestMapping("/api/calls/{id:\\d+}/pointer")
public class CallPointerApiRestController {

    private final CallApiRestController calls;
    private final CallPointerService pointers;

    public CallPointerApiRestController(CallApiRestController calls, CallPointerService pointers) {
        this.calls = calls;
        this.pointers = pointers;
    }

    /** POST /api/calls/{id}/pointer/mute: 200 {muted: true}; 403 NOT_A_MODERATOR, NOT_IN_CALL. */
    @PostMapping("/mute")
    public CallPointerService.View mute(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return pointers.mute(calls.signedIn(authentication, request), id, true);
    }

    /** POST /api/calls/{id}/pointer/unmute: 200 {muted: false}. */
    @PostMapping("/unmute")
    public CallPointerService.View unmute(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return pointers.mute(calls.signedIn(authentication, request), id, false);
    }
}
