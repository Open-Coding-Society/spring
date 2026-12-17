package com.open.spring.mvc.calls.hours;

import java.util.Map;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The mentor hours ledger (MentorHoursService), signed-in routes behind the calls page check:
 * <ul>
 * <li>GET /api/mentor-hours/mine - a mentor's own hours and totals;</li>
 * <li>GET /api/mentor-hours?status=pending|approved|rejected|all - every hour, for teachers and admins;</li>
 * <li>POST /api/mentor-hours/{id}/approve {minutes, note} and .../reject {note} - teachers and admins, once;</li>
 * <li>GET /api/mentor-hours/log?uid= - approved hours, for staff or the mentor themselves.</li>
 * </ul>
 * Refusals: 403 NOT_A_MENTOR, NOT_STAFF or NOT_YOURS, 404 HOURS_NOT_FOUND or PERSON_NOT_FOUND, 409 NOT_PENDING,
 * 400 BAD_MINUTES, NOTE_REQUIRED, NOTE_TOO_LONG or BAD_STATUS.
 */
@RestController
@RequestMapping("/api/mentor-hours")
public class MentorHoursApiRestController {

    /** A decision as the page sends it. */
    public record Decision(Integer minutes, String note) {}

    private final CallApiRestController calls;
    private final MentorHoursService hours;

    public MentorHoursApiRestController(CallApiRestController calls, MentorHoursService hours) {
        this.calls = calls;
        this.hours = hours;
    }

    @GetMapping("/mine")
    public Map<String, Object> mine(Authentication authentication, HttpServletRequest request) {
        return hours.mine(calls.signedIn(authentication, request));
    }

    @GetMapping
    public Map<String, Object> queue(@RequestParam(required = false) String status, Authentication authentication,
            HttpServletRequest request) {
        return hours.queue(calls.signedIn(authentication, request), status);
    }

    @PostMapping("/{id:\\d+}/approve")
    public Map<String, Object> approve(@PathVariable long id, @RequestBody(required = false) Decision body,
            Authentication authentication, HttpServletRequest request) {
        Decision decision = body == null ? new Decision(null, null) : body;
        return hours.approve(calls.signedIn(authentication, request), id, decision.minutes(), decision.note());
    }

    @PostMapping("/{id:\\d+}/reject")
    public Map<String, Object> reject(@PathVariable long id, @RequestBody(required = false) Decision body,
            Authentication authentication, HttpServletRequest request) {
        return hours.reject(calls.signedIn(authentication, request), id, body == null ? null : body.note());
    }

    @GetMapping("/log")
    public Map<String, Object> log(@RequestParam(required = false) String uid, Authentication authentication,
            HttpServletRequest request) {
        return hours.log(calls.signedIn(authentication, request), uid);
    }
}
