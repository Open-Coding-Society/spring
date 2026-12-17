package com.open.spring.mvc.calls.guests;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.security.CallKeyRoute;
import com.open.spring.mvc.calls.security.CallRoles;

/**
 * A Silent Demo Night door code on the two booth routes: the key filter turns a code that is still open
 * into ROLE_CALL_GUEST with the principal "code:<id>"; any other is 401 CODE_EXPIRED. The phone sends it as
 * a Bearer header, never in a URL. While booth watching is off, the routes answer 404 GUESTS_OFF.
 */
@Component
public class CallGuestCodeKeyRoute implements CallKeyRoute {

    static final Set<String> PATHS = Set.of("/api/calls/guests/booths", "/api/calls/guests/watch");

    private final CallGuestCodes codes;
    private final CallsProperties properties;
    private final CallGuestProperties guests;

    public CallGuestCodeKeyRoute(CallGuestCodes codes, CallsProperties properties, CallGuestProperties guests) {
        this.codes = codes;
        this.properties = properties;
        this.guests = guests;
    }

    @Override
    public Set<String> paths() {
        return PATHS;
    }

    @Override
    public String role() {
        return CallRoles.GUEST;
    }

    @Override
    public String header() {
        return BEARER;
    }

    @Override
    public Optional<String> principalFor(String key) {
        return codes.principalFor(key);
    }

    @Override
    public Optional<String> disabledReason() {
        if (!properties.isEnabled()) {
            return Optional.of("calls_disabled");
        }
        return guests.isWatchEnabled() ? Optional.empty() : Optional.of("GUESTS_OFF");
    }

    @Override
    public String refusedReason() {
        return CallGuestCodes.EXPIRED;
    }
}
