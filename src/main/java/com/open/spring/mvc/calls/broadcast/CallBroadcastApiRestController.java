package com.open.spring.mvc.calls.broadcast;

import java.util.List;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Broadcasts and the student station. Staff: GET and POST /api/calls/broadcasts, POST /{id}/pass and
 * /{id}/end (an end before the beat is the console's Cancel), GET /requests and POST
 * /requests/{id}/approve. Members: POST /requests, GET /requests/mine, POST /requests/{id}/cancel and
 * /requests/{id}/pass. A paired TV's key: POST /watch. Staff set a screen's channels with PUT
 * /api/calls/displays/{id}/channels. Each handler checks the role again (CallRoles), whatever the
 * security rules let through.
 */
@RestController
@RequestMapping("/api/calls")
public class CallBroadcastApiRestController {

    private static final String ID = "{id:[A-Za-z0-9_-]{16}}";

    /** POST /watch's body: which broadcast the TV wants to watch. */
    public record WatchRequest(String id) {}

    /** PUT /api/calls/displays/{id}/channels's body. */
    public record ChannelsRequest(Boolean school, List<String> courses) {}

    /** A screen's channels, as set. */
    public record ChannelsAnswer(long id, boolean school, List<String> courses) {}

    private final CallApiRestController calls;
    private final CallBroadcastService broadcasts;
    private final CallBroadcastRequests requests;

    public CallBroadcastApiRestController(CallApiRestController calls, CallBroadcastService broadcasts,
            CallBroadcastRequests requests) {
        this.calls = calls;
        this.broadcasts = broadcasts;
        this.requests = requests;
    }

    @GetMapping("/broadcasts")
    public CallBroadcastService.Overview overview(Authentication authentication, HttpServletRequest request) {
        return broadcasts.overview(staff(authentication, request));
    }

    @PostMapping("/broadcasts")
    public CallBroadcastService.Answer start(@RequestBody(required = false) CallBroadcastService.StartRequest body,
            Authentication authentication, HttpServletRequest request) {
        Person person = staff(authentication, request);
        if (body == null) {
            throw CallBroadcastService.badBroadcast();
        }
        return broadcasts.start(person, body);
    }

    @PostMapping("/broadcasts/" + ID + "/pass")
    public Object pass(@PathVariable String id, Authentication authentication, HttpServletRequest request) {
        return broadcasts.pass(staff(authentication, request), id);
    }

    @PostMapping("/broadcasts/" + ID + "/end")
    public CallBroadcastService.Answer end(@PathVariable String id, Authentication authentication,
            HttpServletRequest request) {
        return broadcasts.end(staff(authentication, request), id);
    }

    /** A paired TV's watch pass: its key made the principal "display:<screen id>" (CallBroadcastWatchKeyRoute). */
    @PostMapping("/broadcasts/watch")
    public Object watch(@RequestBody(required = false) WatchRequest body, Authentication authentication,
            HttpServletRequest request) {
        calls.fromPages(request);
        long screen = screenOf(authentication).orElseThrow(() -> new CallException(HttpStatus.UNAUTHORIZED, "UNPAIRED"));
        return broadcasts.watch(screen, body == null ? null : body.id());
    }

    @PostMapping("/broadcasts/requests")
    public CallBroadcastRequests.Answer ask(@RequestBody(required = false) CallBroadcastRequests.Ask body,
            Authentication authentication, HttpServletRequest request) {
        return requests.ask(calls.signedIn(authentication, request), body);
    }

    @GetMapping("/broadcasts/requests")
    public CallBroadcastRequests.Listing forStaff(@RequestParam(value = "course", required = false) String course,
            Authentication authentication, HttpServletRequest request) {
        return requests.forStaff(staff(authentication, request), course);
    }

    @GetMapping("/broadcasts/requests/mine")
    public CallBroadcastRequests.Listing mine(Authentication authentication, HttpServletRequest request) {
        return requests.mine(calls.signedIn(authentication, request));
    }

    @PostMapping("/broadcasts/requests/" + ID + "/approve")
    public CallBroadcastRequests.Answer approve(@PathVariable String id,
            @RequestBody(required = false) CallBroadcastRequests.Approval body, Authentication authentication,
            HttpServletRequest request) {
        return requests.approve(staff(authentication, request), id, body);
    }

    @PostMapping("/broadcasts/requests/" + ID + "/cancel")
    public CallBroadcastRequests.Answer cancel(@PathVariable String id, Authentication authentication,
            HttpServletRequest request) {
        return requests.cancel(calls.signedIn(authentication, request), id);
    }

    @PostMapping("/broadcasts/requests/" + ID + "/pass")
    public Object segmentPass(@PathVariable String id, Authentication authentication, HttpServletRequest request) {
        return requests.pass(calls.signedIn(authentication, request), id);
    }

    @PutMapping("/displays/{id:\\d+}/channels")
    public ChannelsAnswer setChannels(@PathVariable long id, @RequestBody(required = false) ChannelsRequest body,
            Authentication authentication, HttpServletRequest request) {
        CallBroadcastChannels.Channels set = broadcasts.setChannels(staff(authentication, request), id,
                body == null ? null : body.school(), body == null ? List.of() : body.courses());
        return new ChannelsAnswer(id, set.school(), set.courses());
    }

    private Person staff(Authentication authentication, HttpServletRequest request) {
        Person person = calls.signedIn(authentication, request);
        CallRoles.requireStaff(person);
        return person;
    }

    private static Optional<Long> screenOf(Authentication authentication) {
        String name = authentication == null ? null : authentication.getName();
        if (name == null || !name.startsWith("display:")) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(name.substring("display:".length())));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
