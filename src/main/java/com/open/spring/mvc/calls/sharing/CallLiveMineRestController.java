package com.open.spring.mvc.calls.sharing;

import java.util.List;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/** GET /api/calls/live/mine: the live calls the signed-in person is in now (signed in; a member route). */
@RestController
public class CallLiveMineRestController {

    private final CallApiRestController calls;
    private final CallLiveMine mine;

    public CallLiveMineRestController(CallApiRestController calls, CallLiveMine mine) {
        this.calls = calls;
        this.mine = mine;
    }

    @GetMapping("/api/calls/live/mine")
    public List<CallLiveMine.Mine> mine(Authentication authentication, HttpServletRequest request) {
        return mine.of(calls.signedIn(authentication, request));
    }
}
