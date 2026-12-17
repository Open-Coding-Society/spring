package com.open.spring.mvc.calls.code;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/** Share code: the latest snapshot for a late joiner, and Stop. Member routes; the handler checks who. */
@RestController
@RequestMapping("/api/calls/{id:\\d+}/code")
public class CallCodeApiRestController {

    private final CallApiRestController calls;
    private final CallCodeSnapshots snapshots;

    public CallCodeApiRestController(CallApiRestController calls, CallCodeSnapshots snapshots) {
        this.calls = calls;
        this.snapshots = snapshots;
    }

    /** GET /api/calls/{id}/code: 200 the latest snapshot, or 204 while nobody shares. */
    @GetMapping
    public ResponseEntity<CallCodeSnapshots.Snapshot> current(@PathVariable long id, Authentication authentication,
            HttpServletRequest request) {
        return snapshots.current(calls.signedIn(authentication, request), id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** DELETE /api/calls/{id}/code: 204; the sharer or a moderator. */
    @DeleteMapping
    public ResponseEntity<Void> stop(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        snapshots.stop(calls.signedIn(authentication, request), id);
        return ResponseEntity.noContent().build();
    }
}
