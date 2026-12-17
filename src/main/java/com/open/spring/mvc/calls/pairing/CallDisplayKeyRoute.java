package com.open.spring.mvc.calls.pairing;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallConnectionService;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.security.CallKeyRoute;
import com.open.spring.mvc.calls.security.CallRoles;

/**
 * A paired TV's key on its two routes: the key filter (CallKeyAuthenticationFilter) turns a key whose
 * code can still be typed, or whose screen is paired, into ROLE_CALL_DISPLAY with the principal
 * "display:<screen id>". A key that doesn't is 401 UNPAIRED, so the TV asks for a new code.
 */
@Component
public class CallDisplayKeyRoute implements CallKeyRoute {

    static final Set<String> PATHS = Set.of("/api/calls/displays/pass", "/api/calls/displays/feed");

    private final CallDisplayClaimService claims;
    private final CallsProperties properties;

    public CallDisplayKeyRoute(CallDisplayClaimService claims, CallsProperties properties) {
        this.claims = claims;
        this.properties = properties;
    }

    @Override
    public Set<String> paths() {
        return PATHS;
    }

    @Override
    public String role() {
        return CallRoles.DISPLAY;
    }

    @Override
    public String header() {
        return BEARER;
    }

    @Override
    public Optional<String> principalFor(String key) {
        return claims.usable(key).map(claim -> "display:" + claim.getId());
    }

    @Override
    public Optional<String> disabledReason() {
        if (!properties.isEnabled()) {
            return Optional.of("calls_disabled");
        }
        if (!properties.getDisplay().isPairingEnabled()) {
            return Optional.of("pairing_disabled");
        }
        return Optional.empty();
    }

    @Override
    public String refusedReason() {
        return CallConnectionService.UNPAIRED;
    }
}
