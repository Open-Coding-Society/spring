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

/** Our site on the TV (CallSites): PUT shows a site or works the remote, DELETE stops it. */
@RestController
@RequestMapping("/api/calls/{id:\\d+}/site")
public class CallSiteController {

    private final CallApiRestController calls;
    private final CallSites sites;

    public CallSiteController(CallApiRestController calls, CallSites sites) {
        this.calls = calls;
        this.sites = sites;
    }

    /** PUT {url} | {action: reload|home} | {path}: 200 the site section; 400 SITE_NOT_ALLOWED; 403 NOT_ALLOWED. */
    @PutMapping
    public CallSites.State show(@PathVariable long id, @RequestBody(required = false) CallSites.SiteRequest body,
            Authentication authentication, HttpServletRequest request) {
        return sites.show(calls.signedIn(authentication, request), id, body);
    }

    /** DELETE: 204; the TV goes back to the room screen. */
    @DeleteMapping
    public ResponseEntity<Void> stop(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        sites.stop(calls.signedIn(authentication, request), id);
        return ResponseEntity.noContent().build();
    }
}
