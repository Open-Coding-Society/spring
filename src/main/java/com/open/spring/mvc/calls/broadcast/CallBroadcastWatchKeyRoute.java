package com.open.spring.mvc.calls.broadcast;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallConnectionService;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.pairing.CallDisplayClaimService;
import com.open.spring.mvc.calls.security.CallKeyRoute;
import com.open.spring.mvc.calls.security.CallRoles;

/**
 * A paired TV's key on POST /api/calls/broadcasts/watch, where it asks for the pass that lets it watch
 * a broadcast with media: the key filter makes a paired screen's key ROLE_CALL_DISPLAY with the
 * principal "display:<screen id>", as on the TV's own routes (CallDisplayKeyRoute).
 */
@Component
public class CallBroadcastWatchKeyRoute implements CallKeyRoute {

    public static final String PATH = "/api/calls/broadcasts/watch";

    private final CallDisplayClaimService claims;
    private final CallsProperties properties;
    private final CallBroadcastSettings settings;

    public CallBroadcastWatchKeyRoute(CallDisplayClaimService claims, CallsProperties properties,
            CallBroadcastSettings settings) {
        this.claims = claims;
        this.properties = properties;
        this.settings = settings;
    }

    @Override
    public Set<String> paths() {
        return Set.of(PATH);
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
        return claims.usable(key).filter(claim -> claim.getClaimedAt() != null).map(claim -> "display:" + claim.getId());
    }

    @Override
    public Optional<String> disabledReason() {
        if (!properties.isEnabled()) {
            return Optional.of("calls_disabled");
        }
        if (!properties.getDisplay().isPairingEnabled()) {
            return Optional.of("pairing_disabled");
        }
        if (!settings.isEnabled()) {
            return Optional.of("BROADCASTS_OFF");
        }
        return Optional.empty();
    }

    @Override
    public String refusedReason() {
        return CallConnectionService.UNPAIRED;
    }
}
