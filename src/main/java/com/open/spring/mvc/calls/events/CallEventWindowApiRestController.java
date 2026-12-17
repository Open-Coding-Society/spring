package com.open.spring.mvc.calls.events;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.events.CallEventWindowService.WindowRequest;
import com.open.spring.mvc.calls.events.CallEventWindowService.WindowView;

import jakarta.servlet.http.HttpServletRequest;

/**
 * An event's times on its room (CallEventWindowService), member routes; moderators are checked in the service:
 * <ul>
 * <li>PUT /api/calls/{id}/windows {sourceKey, title, startsAt, endsAt, timezone} - saves or moves the event
 * page's window: 200 {id, sourceKey, title, startsAt, opensAt, endsAt, timezone};</li>
 * <li>GET /api/calls/{id}/windows - the room's windows that haven't ended, for anyone allowed in the room;</li>
 * <li>DELETE /api/calls/{id}/windows/{windowId} - 204.</li>
 * </ul>
 * Refusals: 403 NOT_A_MODERATOR or NOT_A_MEMBER, 400 BAD_WINDOW, 404 CALL_NOT_FOUND or WINDOW_NOT_FOUND.
 */
@RestController
@RequestMapping("/api/calls")
public class CallEventWindowApiRestController {

    private final CallApiRestController calls;
    private final CallEventWindowService windows;

    public CallEventWindowApiRestController(CallApiRestController calls, CallEventWindowService windows) {
        this.calls = calls;
        this.windows = windows;
    }

    @PutMapping("/{id:\\d+}/windows")
    public WindowView save(@PathVariable long id, @RequestBody(required = false) WindowRequest body,
            Authentication authentication, HttpServletRequest request) {
        return windows.save(calls.signedIn(authentication, request), id, body);
    }

    @GetMapping("/{id:\\d+}/windows")
    public List<WindowView> list(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return windows.list(calls.signedIn(authentication, request), id);
    }

    @DeleteMapping("/{id:\\d+}/windows/{windowId:\\d+}")
    public ResponseEntity<Void> delete(@PathVariable long id, @PathVariable long windowId, Authentication authentication,
            HttpServletRequest request) {
        windows.delete(calls.signedIn(authentication, request), id, windowId);
        return ResponseEntity.noContent().build();
    }
}
