package com.open.spring.mvc.calls.wall;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/** The supervision wall's routes: staff only, in the filter (permissions.json) and in CallWallService. */
@RestController
@RequestMapping("/api/calls/wall")
public class CallWallApiRestController {

    private final CallApiRestController calls;
    private final CallWallService wall;

    public CallWallApiRestController(CallApiRestController calls, CallWallService wall) {
        this.calls = calls;
        this.wall = wall;
    }

    /** POST /api/calls/wall/passes {callIds}: a tile per call, with a watch pass for each live one. */
    @PostMapping("/passes")
    public List<CallWallService.Tile> passes(@RequestBody(required = false) CallWallService.PassesRequest body,
            Authentication authentication, HttpServletRequest request) {
        return wall.passes(calls.signedIn(authentication, request), body);
    }

    /** POST /api/calls/wall/listen {callId}: 200 {listening}. */
    @PostMapping("/listen")
    public CallWallService.Listening listen(@RequestBody(required = false) CallWallService.ListenRequest body,
            Authentication authentication, HttpServletRequest request) {
        return wall.listen(calls.signedIn(authentication, request), body);
    }

    /** DELETE /api/calls/wall: 204; the wall's passes get nobody in again. */
    @DeleteMapping
    public ResponseEntity<Void> leave(Authentication authentication, HttpServletRequest request) {
        wall.leave(calls.signedIn(authentication, request));
        return ResponseEntity.noContent().build();
    }
}
