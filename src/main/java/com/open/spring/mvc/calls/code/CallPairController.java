package com.open.spring.mvc.calls.code;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/** Pair mode (CallPairs): PUT starts it or moves it on, DELETE ends it. */
@RestController
@RequestMapping("/api/calls/{id:\\d+}/pair")
public class CallPairController {

    private final CallApiRestController calls;
    private final CallPairs pairs;

    public CallPairController(CallApiRestController calls, CallPairs pairs) {
        this.calls = calls;
        this.pairs = pairs;
    }

    /** PUT {action: start|next|pause|resume, order, mentorCanDrive}: 200 the pair section; 409 PAIR_NEEDS_TWO. */
    @PutMapping
    public CallPairs.State act(@PathVariable long id, @RequestBody(required = false) CallPairs.PairRequest body,
            Authentication authentication, HttpServletRequest request) {
        return pairs.act(calls.signedIn(authentication, request), id, body);
    }

    /** DELETE: 204; pair mode ends for everyone. */
    @DeleteMapping
    public ResponseEntity<Void> end(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        pairs.end(calls.signedIn(authentication, request), id);
        return ResponseEntity.noContent().build();
    }
}
