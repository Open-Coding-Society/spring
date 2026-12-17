package com.open.spring.mvc.calls.pairing;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.kit.CallPassGuard;

/** A paired screen's pass gets in only while its screen is still paired with that room (CallDisplayClaimService.admits). */
@Component
public class CallDisplayPassGuard implements CallPassGuard {

    private final CallDisplayClaimService claims;

    public CallDisplayPassGuard(CallDisplayClaimService claims) {
        this.claims = claims;
    }

    @Override
    public boolean admits(String identity, String roomName) {
        return claims.admits(identity, roomName);
    }
}
