package com.open.spring.mvc.calls.guests;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Silent Demo Night. A moderator's door codes (signed in): POST and GET /api/calls/guest-codes and DELETE
 * /api/calls/guest-codes/{id}. A guest's phone, with the door code as its Bearer key (CallGuestCodeKeyRoute):
 * POST /api/calls/guests/booths and POST /api/calls/guests/watch {roomId}, counted per address.
 */
@RestController
public class CallGuestCodeRestController {

    public record WatchRequest(Long roomId) {}

    private final CallApiRestController calls;
    private final CallGuestCodes codes;
    private final CallGuestLimits limits;

    public CallGuestCodeRestController(CallApiRestController calls, CallGuestCodes codes, CallGuestLimits limits) {
        this.calls = calls;
        this.codes = codes;
        this.limits = limits;
    }

    /** POST /api/calls/guest-codes {eventSlug, roomIds, hours?, mediaReleaseOnFile: true} - the code, once. */
    @PostMapping("/api/calls/guest-codes")
    public CallGuestCodes.CodeCreated create(@RequestBody CallGuestCodes.CodeRequest body, Authentication authentication,
            HttpServletRequest request) {
        return codes.create(calls.signedIn(authentication, request), body);
    }

    @GetMapping("/api/calls/guest-codes")
    public List<CallGuestCodes.CodeView> list(@RequestParam(required = false) String event,
            Authentication authentication, HttpServletRequest request) {
        return codes.list(calls.signedIn(authentication, request), event);
    }

    @DeleteMapping("/api/calls/guest-codes/{id:\\d+}")
    public ResponseEntity<Void> revoke(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        Person person = calls.signedIn(authentication, request);
        codes.revoke(person, id);
        return ResponseEntity.noContent().build();
    }

    /** POST /api/calls/guests/booths - the event's booths; 401 CODE_EXPIRED. */
    @PostMapping("/api/calls/guests/booths")
    public CallGuestCodes.Booths booths(Authentication authentication, HttpServletRequest request) {
        String principal = guest(authentication, request);
        return codes.booths(principal);
    }

    /** POST /api/calls/guests/watch {roomId} - a watch-only pass for that booth's shown screens. */
    @PostMapping("/api/calls/guests/watch")
    public CallTokenService.JoinToken watch(@RequestBody WatchRequest body, Authentication authentication,
            HttpServletRequest request) {
        String principal = guest(authentication, request);
        return codes.watch(principal, body == null ? null : body.roomId());
    }

    private String guest(Authentication authentication, HttpServletRequest request) {
        calls.fromPages(request);
        boolean isGuest = authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> CallRoles.GUEST.equals(authority.getAuthority()));
        if (!isGuest) {
            throw new CallException(HttpStatus.UNAUTHORIZED, CallGuestCodes.EXPIRED);
        }
        limits.booths(request);
        return authentication.getName();
    }
}
