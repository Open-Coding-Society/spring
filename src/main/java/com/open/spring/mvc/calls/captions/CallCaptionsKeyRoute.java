package com.open.spring.mvc.calls.captions;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.security.CallKeyRoute;
import com.open.spring.mvc.calls.security.CallKeys;
import com.open.spring.mvc.calls.security.CallRoles;

/**
 * The caption bot's key on its two routes, in X-Caption-Bot-Key (never a URL): the key filter makes the
 * configured key ROLE_CALL_CAPTIONS with the principal "caption-bot". While captions are off or the
 * key is blank every request to these paths answers 404 CAPTIONS_OFF.
 */
@Component
public class CallCaptionsKeyRoute implements CallKeyRoute {

    public static final String HEADER = "X-Caption-Bot-Key";
    public static final String ROOMS = "/api/calls/captions/rooms";
    public static final String PASS = "/api/calls/captions/pass";
    public static final String PRINCIPAL = "caption-bot";

    private final CallCaptionsSettings settings;

    public CallCaptionsKeyRoute(CallCaptionsSettings settings) {
        this.settings = settings;
    }

    @Override
    public Set<String> paths() {
        return Set.of(ROOMS, PASS);
    }

    @Override
    public String role() {
        return CallRoles.CAPTIONS;
    }

    @Override
    public String header() {
        return HEADER;
    }

    @Override
    public Optional<String> principalFor(String key) {
        return valid(key) ? Optional.of(PRINCIPAL) : Optional.empty();
    }

    @Override
    public Optional<String> disabledReason() {
        return settings.hasBot() ? Optional.empty() : Optional.of("CAPTIONS_OFF");
    }

    /** Whether this is the configured bot key, compared by hash in constant time. */
    boolean valid(String key) {
        return settings.hasBot() && CallKeys.matches(key, CallKeys.hash(settings.getBotKey()));
    }
}
