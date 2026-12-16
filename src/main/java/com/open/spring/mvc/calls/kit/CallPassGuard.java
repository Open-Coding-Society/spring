package com.open.spring.mvc.calls.kit;

/**
 * A check on a device's pass when it arrives in a call room or its screen subgroup: a paired TV's pass
 * is good only while the TV is still paired to that room, so an unpaired TV's pass gets nobody in.
 * Every guard must admit an identity; one a guard doesn't know is admitted by it.
 */
public interface CallPassGuard {

    boolean admits(String identity, String roomName);
}
