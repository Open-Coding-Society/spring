package com.open.spring.mvc.capstone.andon;

import java.util.Map;

import org.springframework.http.ResponseEntity;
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

import jakarta.servlet.http.HttpServletRequest;

/**
 * /api/andon, the capstone team pulse (docs/andon.md). Every route is the calls API's: an OCS page's request
 * (Origin, X-Origin: client, JSON on writes), signed in, and 404 calls_disabled while calls are off.
 */
@RestController
@RequestMapping("/api/andon")
public class AndonApiRestController {

    /** PUT body: GREEN, YELLOW or RED, and for yellow or red why, which only staff read. */
    public record LightRequest(String color, String reason) {}

    private final CallApiRestController calls;
    private final AndonService andon;

    public AndonApiRestController(CallApiRestController calls, AndonService andon) {
        this.calls = calls;
        this.andon = andon;
    }

    @PutMapping("/{groupId:\\d+}")
    public ResponseEntity<Map<String, Object>> set(@PathVariable long groupId, @RequestBody LightRequest body,
            Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(andon.set(calls.signedIn(authentication, request), groupId, body.color(), body.reason()));
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> read(@RequestParam(required = false) String course,
            @RequestParam(required = false) Long group, Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(andon.read(calls.signedIn(authentication, request), course, group));
    }

    @PostMapping("/{groupId:\\d+}/acknowledge")
    public ResponseEntity<Map<String, Object>> acknowledge(@PathVariable long groupId, Authentication authentication,
            HttpServletRequest request) {
        return ResponseEntity.ok(andon.acknowledge(calls.signedIn(authentication, request), groupId));
    }

    @GetMapping("/history")
    public ResponseEntity<Map<String, Object>> history(@RequestParam(required = false) String course,
            @RequestParam(required = false) String from, Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(andon.history(calls.signedIn(authentication, request), course, from));
    }
}
