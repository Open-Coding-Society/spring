package com.open.spring.mvc.calls.guests;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.person.Person;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The outside line. A moderator's invites (signed in): POST and GET /api/calls/{id}/invites and DELETE
 * /api/calls/invites/{inviteId}. The guest page's two free routes, which need only an OCS page and the
 * link's token in the body (never in a URL): POST /api/calls/guests/invite-info and POST
 * /api/calls/guests/join, counted per address. Refusals are {"reason": ...}.
 */
@RestController
public class CallGuestRestController {

    /** The free routes' body: the token from the link's #invite=... */
    public record TokenRequest(String token) {}

    private final CallApiRestController calls;
    private final CallGuestInvites invites;
    private final CallGuestSpeakers speakers;
    private final CallGuestLimits limits;

    public CallGuestRestController(CallApiRestController calls, CallGuestInvites invites, CallGuestSpeakers speakers,
            CallGuestLimits limits) {
        this.calls = calls;
        this.invites = invites;
        this.speakers = speakers;
        this.limits = limits;
    }

    /**
     * POST /api/calls/{id}/invites {guestName, organization?, startsAt?, minutes, releasesOnFile: true} - 200
     * {id, token, guestName, organization, startsAt, endsAt}; 400 RELEASES_REQUIRED or INVITE_NOT_VALID, 403
     * NOT_A_MODERATOR, 404 GUESTS_OFF.
     */
    @PostMapping("/api/calls/{id:\\d+}/invites")
    public CallGuestInvites.InviteCreated create(@PathVariable long id, @RequestBody CallGuestInvites.InviteRequest body,
            Authentication authentication, HttpServletRequest request) {
        Person person = calls.signedIn(authentication, request);
        return invites.create(person, id, body);
    }

    /** GET /api/calls/{id}/invites - the room's invites still to come or under way, never their tokens. */
    @GetMapping("/api/calls/{id:\\d+}/invites")
    public List<CallGuestInvites.InviteView> list(@PathVariable long id, Authentication authentication,
            HttpServletRequest request) {
        Person person = calls.signedIn(authentication, request);
        return invites.list(person, id);
    }

    /** DELETE /api/calls/invites/{inviteId} - 204; the guest leaves the call at once. */
    @DeleteMapping("/api/calls/invites/{inviteId:\\d+}")
    public ResponseEntity<Void> revoke(@PathVariable long inviteId, Authentication authentication,
            HttpServletRequest request) {
        Person person = calls.signedIn(authentication, request);
        speakers.revoke(person, inviteId);
        return ResponseEntity.noContent().build();
    }

    /** POST /api/calls/guests/invite-info {token} - who the invite is for; 404 INVITE_EXPIRED or GUESTS_OFF, 429 SLOW_DOWN. */
    @PostMapping("/api/calls/guests/invite-info")
    public CallGuestInvites.InviteInfo info(@RequestBody TokenRequest body, HttpServletRequest request) {
        calls.fromPages(request);
        invites.requireOn();
        limits.invite(request);
        return invites.info(body == null ? null : body.token());
    }

    /**
     * POST /api/calls/guests/join {token} - the guest's pass; 409 WAITING_FOR_SUPERVISOR, INVITE_EARLY or PAUSED
     * (the page waits and asks again), 404 INVITE_EXPIRED, 503 MEDIA_UNAVAILABLE, 429 SLOW_DOWN.
     */
    @PostMapping("/api/calls/guests/join")
    public CallGuestSpeakers.GuestPass join(@RequestBody TokenRequest body, HttpServletRequest request) {
        calls.fromPages(request);
        invites.requireOn();
        limits.invite(request);
        return speakers.join(body == null ? null : body.token());
    }
}
