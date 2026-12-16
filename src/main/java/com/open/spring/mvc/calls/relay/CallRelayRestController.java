package com.open.spring.mvc.calls.relay;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;
import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/**
 * POST /api/calls/relay {callId, channel, payload, to?} - 204. A member route the site-wide rate limit
 * skips (an exact path in security.rate-limit.exempt-paths), since a pointer may post four times a
 * second; CallRelayService holds each person to each channel's own rate instead.
 */
@RestController
@RequestMapping("/api/calls/relay")
public class CallRelayRestController {

    /** One relay post; to is the identity it is for, or null for everyone in the call. */
    public record RelayRequest(Long callId, String channel, JsonNode payload, String to) {}

    private final CallApiRestController calls;
    private final CallRelayService relay;

    public CallRelayRestController(CallApiRestController calls, CallRelayService relay) {
        this.calls = calls;
        this.relay = relay;
    }

    @PostMapping
    public ResponseEntity<Void> post(@RequestBody RelayRequest body, Authentication authentication,
            HttpServletRequest request) {
        relay.post(calls.signedIn(authentication, request), body.callId(), body.channel(), body.payload(), body.to());
        return ResponseEntity.noContent().build();
    }
}
