package com.open.spring.mvc.calls.settings;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/**
 * GET /api/calls/settings for a signed-in page, and GET /api/calls/settings/public for a page nobody
 * signed into yet (a TV showing its pairing code), which gets the switches only. Both come only from
 * the OCS pages and answer 404 calls_disabled while calls are off.
 */
@RestController
@RequestMapping("/api/calls/settings")
public class CallSettingsRestController {

    private final CallApiRestController calls;
    private final CallSettingsService settings;

    public CallSettingsRestController(CallApiRestController calls, CallSettingsService settings) {
        this.calls = calls;
        this.settings = settings;
    }

    @GetMapping
    public CallSettingsService.Settings forMembers(Authentication authentication, HttpServletRequest request) {
        calls.signedIn(authentication, request);
        return settings.forMembers();
    }

    @GetMapping("/public")
    public CallSettingsService.PublicSettings forEveryone(HttpServletRequest request) {
        calls.fromPages(request);
        return settings.forEveryone();
    }
}
