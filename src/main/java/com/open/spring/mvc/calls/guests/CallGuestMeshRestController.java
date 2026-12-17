package com.open.spring.mvc.calls.guests;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;
import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.MeshRelay;
import com.open.spring.mvc.calls.security.CallRoles;

import jakarta.servlet.http.HttpServletRequest;

/**
 * /api/calls/guests/mesh/*: a guest speaker's page in a mesh call, the same steps as a member's
 * /api/calls/{id}/mesh/* with no call id. The key filter (CallGuestMeshKeyRoute) turned the guest key into
 * the principal "guest:<invite id>"; each route acts for that guest's own identity in the invite's room.
 * beat, signal and state are exempt from the site's limit and counted per key instead. 503 MEDIA_UNAVAILABLE
 * under Galène.
 */
@RestController
@RequestMapping("/api/calls/guests/mesh")
public class CallGuestMeshRestController {

    public record JoinRequest(String token, Boolean shareOnly) {}

    public record ConnectionRequest(String connection) {}

    public record SignalRequest(String connection, String to, JsonNode signal) {}

    public record StateRequest(String connection, Boolean muted, String camera, String screen) {}

    private final CallApiRestController calls;
    private final CallGuestSpeakers speakers;
    private final CallGuestLimits limits;

    public CallGuestMeshRestController(CallApiRestController calls, CallGuestSpeakers speakers, CallGuestLimits limits) {
        this.calls = calls;
        this.speakers = speakers;
        this.limits = limits;
    }

    // The page check, the guest's principal, mesh, and this key's limit for the step.
    private String guest(Authentication authentication, HttpServletRequest request, String step) {
        calls.fromPages(request);
        boolean isGuest = authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> CallRoles.GUEST.equals(authority.getAuthority()));
        if (!isGuest) {
            throw new CallException(HttpStatus.UNAUTHORIZED, CallGuestSpeakers.EXPIRED);
        }
        speakers.requireMesh();
        limits.mesh(authentication.getName(), step);
        return authentication.getName();
    }

    @PostMapping("/join")
    public MeshRelay.Joined join(@RequestBody JoinRequest body, Authentication authentication, HttpServletRequest request) {
        String principal = guest(authentication, request, "join");
        return speakers.meshJoin(principal, body.token(), Boolean.TRUE.equals(body.shareOnly()));
    }

    @PostMapping("/hello")
    public ResponseEntity<Void> hello(@RequestBody ConnectionRequest body, Authentication authentication,
            HttpServletRequest request) {
        speakers.meshHello(guest(authentication, request, "hello"), body.connection());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/beat")
    public ResponseEntity<Void> beat(@RequestBody ConnectionRequest body, Authentication authentication,
            HttpServletRequest request) {
        speakers.meshBeat(guest(authentication, request, "beat"), body.connection());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/signal")
    public ResponseEntity<Void> signal(@RequestBody SignalRequest body, Authentication authentication,
            HttpServletRequest request) {
        String principal = guest(authentication, request, "signal");
        JsonNode signal = body.signal();
        boolean valid = signal != null && signal.isObject() && (signal.has("description") || signal.has("candidate"));
        speakers.meshSignal(principal, body.connection(), body.to(), valid ? signal : null,
                valid ? signal.toString().length() : 0);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/state")
    public ResponseEntity<Void> state(@RequestBody StateRequest body, Authentication authentication,
            HttpServletRequest request) {
        speakers.meshState(guest(authentication, request, "state"), body.connection(), body.muted(), body.camera(),
                body.screen());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/leave")
    public ResponseEntity<Void> leave(@RequestBody ConnectionRequest body, Authentication authentication,
            HttpServletRequest request) {
        speakers.meshLeave(guest(authentication, request, "leave"), body.connection());
        return ResponseEntity.noContent().build();
    }
}
