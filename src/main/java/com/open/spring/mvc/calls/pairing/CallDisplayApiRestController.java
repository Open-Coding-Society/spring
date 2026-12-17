package com.open.spring.mvc.calls.pairing;

import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.security.CallKeys;
import com.open.spring.mvc.calls.security.TrustedClientAddress;

import jakarta.servlet.http.HttpServletRequest;

/**
 * /api/calls/displays: classroom TVs paired with a code. All of it answers 404 pairing_disabled while
 * calls.display.pairing-enabled is false.
 * <ul>
 * <li>POST /codes: anyone, from the pages: a TV's code and key (only their hashes are kept).</li>
 * <li>POST /pass, /feed: the TV's key as a Bearer header (ROLE_CALL_DISPLAY through the key filter);
 * the key is never put in a URL.</li>
 * <li>POST /claim, GET, PUT /{id}, DELETE /{id}: teachers and admins: pair, list, rename, move, renew
 * and unpair screens.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/calls/displays")
public class CallDisplayApiRestController {

    /** POST /pass's body: join asks for a watch pass when the room's call is live (also ?join=1). */
    public record PassRequest(Boolean join) {}

    private final CallApiRestController calls;
    private final CallDisplayClaimService claims;
    private final CallDisplayPassService passes;
    private final CallDisplayFeedService feed;
    private final TrustedClientAddress addresses;

    public CallDisplayApiRestController(CallApiRestController calls, CallDisplayClaimService claims,
            CallDisplayPassService passes, CallDisplayFeedService feed, TrustedClientAddress addresses) {
        this.calls = calls;
        this.claims = claims;
        this.passes = passes;
        this.feed = feed;
        this.addresses = addresses;
    }

    @PostMapping("/codes")
    public CallDisplayClaimService.Code codes(HttpServletRequest request) {
        calls.fromPages(request);
        return claims.openCode(addresses.of(request));
    }

    @PostMapping("/pass")
    public CallDisplayPassService.PassAnswer pass(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "join", required = false) String join,
            @RequestBody(required = false) PassRequest body, HttpServletRequest request) {
        calls.fromPages(request);
        boolean joining = "1".equals(join) || "true".equals(join) || (body != null && Boolean.TRUE.equals(body.join()));
        return passes.pass(CallKeys.bearer(authorization).orElse(null), joining);
    }

    @PostMapping("/feed")
    public Map<String, Object> feed(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody(required = false) CallDisplayFeedService.FeedReport report, HttpServletRequest request) {
        calls.fromPages(request);
        return feed.feed(CallKeys.bearer(authorization).orElse(null), report);
    }

    @PostMapping("/claim")
    public CallDisplayClaimService.Screen claim(@RequestBody CallDisplayClaimService.ClaimRequest body,
            Authentication authentication, HttpServletRequest request) {
        return claims.claim(calls.signedIn(authentication, request), body);
    }

    @GetMapping
    public CallDisplayClaimService.Screens list(Authentication authentication, HttpServletRequest request) {
        return claims.list(calls.signedIn(authentication, request));
    }

    @PutMapping("/{id:\\d+}")
    public CallDisplayClaimService.Screen update(@PathVariable long id,
            @RequestBody CallDisplayClaimService.ScreenChange body, Authentication authentication,
            HttpServletRequest request) {
        return claims.update(calls.signedIn(authentication, request), id, body);
    }

    @DeleteMapping("/{id:\\d+}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unpair(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        claims.unpair(calls.signedIn(authentication, request), id);
    }
}
