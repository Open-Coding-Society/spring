package com.open.spring.mvc.calls.video;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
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
 * Play a video on the TV. Member routes (data/permissions.json); CallVideoService checks who may on each
 * request (moderators start, or anyone with calls.video.students; the starter or a moderator works the
 * remote) and answers 404 VIDEO_OFF while calls.video.enabled is off.
 */
@RestController
@RequestMapping("/api/calls/{id:\\d+}/video")
public class CallVideoApiRestController {

    private final CallApiRestController calls;
    private final CallVideoService video;

    public CallVideoApiRestController(CallApiRestController calls, CallVideoService video) {
        this.calls = calls;
        this.video = video;
    }

    /** PUT /api/calls/{id}/video {link}: 200 the video, paused at its start; 400 VIDEO_LINK_NOT_ALLOWED. */
    @PutMapping
    public CallVideoService.View start(@PathVariable long id, @RequestBody(required = false) CallVideoService.LinkRequest body,
            Authentication authentication, HttpServletRequest request) {
        return video.start(calls.signedIn(authentication, request), id, body);
    }

    /** POST /api/calls/{id}/video/state {playing, position, volume}: 200 the state, stamped with Spring's time. */
    @PostMapping("/state")
    public CallVideoService.View remote(@PathVariable long id, @RequestBody(required = false) CallVideoService.StateRequest body,
            Authentication authentication, HttpServletRequest request) {
        return video.remote(calls.signedIn(authentication, request), id, body);
    }

    /** GET /api/calls/{id}/video: 200 what is playing, or 204 when nothing is. */
    @GetMapping
    public ResponseEntity<CallVideoService.View> current(@PathVariable long id, Authentication authentication,
            HttpServletRequest request) {
        return video.current(calls.signedIn(authentication, request), id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** DELETE /api/calls/{id}/video: 204; the video leaves every screen. */
    @DeleteMapping
    public ResponseEntity<Void> stop(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        video.stop(calls.signedIn(authentication, request), id);
        return ResponseEntity.noContent().build();
    }
}
