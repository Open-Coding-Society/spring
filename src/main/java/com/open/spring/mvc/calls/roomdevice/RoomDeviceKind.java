package com.open.spring.mvc.calls.roomdevice;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.kit.CallServiceIdentityKind;

/** The room's own camera and mic: a service identity, never a person, a student or a supervisor. */
@Component
public class RoomDeviceKind implements CallServiceIdentityKind {

    public static final String KIND = "room-device";

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public String label() {
        return "Room device";
    }
}
