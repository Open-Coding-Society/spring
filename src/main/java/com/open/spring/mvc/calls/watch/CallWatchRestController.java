package com.open.spring.mvc.calls.watch;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallTokenService;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The lap screen (docs/calls-lap-screen.md): POST /api/calls/{id}/lap/open and /lap/close (moderators,
 * 204; 403 NOT_A_MODERATOR, 503 MEDIA_UNAVAILABLE) and POST /api/calls/{id}/watch, a watch-only pass into
 * the room's screen subgroup (200; 403 WATCH_STAFF_ONLY or WAITING_FOR_SUPERVISOR, 409 WATCH_CLOSED or
 * WATCH_FULL, 503 MEDIA_UNAVAILABLE under mesh). Member routes; who may is checked here.
 */
@RestController
@RequestMapping("/api/calls")
public class CallWatchRestController {

    private final CallApiRestController calls;
    private final CallWatchService watch;

    public CallWatchRestController(CallApiRestController calls, CallWatchService watch) {
        this.calls = calls;
        this.watch = watch;
    }

    @PostMapping("/{id:\\d+}/lap/open")
    public ResponseEntity<Void> open(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        watch.open(calls.signedIn(authentication, request), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id:\\d+}/lap/close")
    public ResponseEntity<Void> close(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        watch.close(calls.signedIn(authentication, request), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id:\\d+}/watch")
    public CallTokenService.JoinToken watch(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return watch.watch(calls.signedIn(authentication, request), id);
    }
}
