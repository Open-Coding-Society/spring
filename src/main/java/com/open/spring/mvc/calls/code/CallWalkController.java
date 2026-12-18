package com.open.spring.mvc.calls.code;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/** The pull request walkthrough's position (CallWalks): PUT moves it, DELETE ends it. */
@RestController
@RequestMapping("/api/calls/{id:\\d+}/walk")
public class CallWalkController {

    private final CallApiRestController calls;
    private final CallWalks walks;

    public CallWalkController(CallApiRestController calls, CallWalks walks) {
        this.calls = calls;
        this.walks = walks;
    }

    /** PUT {url, file, hunk, line}: 200 the walk section; 403 NOT_PRESENTER; 429 SLOW_DOWN. */
    @PutMapping
    public CallWalks.State move(@PathVariable long id, @RequestBody(required = false) CallWalks.WalkRequest body,
            Authentication authentication, HttpServletRequest request) {
        return walks.move(calls.signedIn(authentication, request), id, body);
    }

    /** DELETE: 204; every page and the TV leave the walkthrough. */
    @DeleteMapping
    public ResponseEntity<Void> end(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        walks.end(calls.signedIn(authentication, request), id);
        return ResponseEntity.noContent().build();
    }
}
