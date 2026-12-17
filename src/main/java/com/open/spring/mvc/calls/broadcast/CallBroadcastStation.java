package com.open.spring.mvc.calls.broadcast;

import com.open.spring.mvc.calls.kit.CallServiceIdentityKind;

/**
 * An encoder's WHIP station (OBS, ffmpeg): a service identity, never a person. In a call it joins only
 * while a supervisor is connected and leaves with the last one (CallServiceIdentities); a broadcast's
 * station leaves when the teacher's console goes quiet (CallBroadcastService).
 */
public class CallBroadcastStation implements CallServiceIdentityKind {

    public static final String KIND = "whip-station";

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public String label() {
        return "Encoder";
    }
}
