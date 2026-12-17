package com.open.spring.mvc.calls.guests;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.kit.CallPassGuard;

/** A booth guest's pass works only in its own booth, while its door code is open and a teacher is there. */
@Component
public class CallBoothPassGuard implements CallPassGuard {

    private final CallGuestCodes codes;

    public CallBoothPassGuard(CallGuestCodes codes) {
        this.codes = codes;
    }

    @Override
    public boolean admits(String identity, String roomName) {
        return codes.admits(identity, roomName);
    }
}
