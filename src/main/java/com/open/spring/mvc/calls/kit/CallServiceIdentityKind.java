package com.open.spring.mvc.calls.kit;

/**
 * A kind of pass that isn't a person's: the caption bot, a WHIP station, a phone controller, a room
 * device. A service identity (CallServiceIdentities.register) is never counted as a person, a student
 * or a supervisor; it is listed in the room's people with service: kind(); it joins only while a
 * supervisor is connected, and CallSupervisor sends it out with WAITING_FOR_SUPERVISOR when the last one leaves.
 */
public interface CallServiceIdentityKind {

    /** The kind's name, like "caption-bot", "whip-station", "controller" or "room-device". */
    String kind();

    /** What people in the call see it called, like "Captions". */
    String label();
}
