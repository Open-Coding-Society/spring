package com.open.spring.mvc.calls.roomdevice;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.kit.CallPassGuard;

/** A room device's pass is good only while its TV is paired with that room and its room device is on. */
@Component
public class RoomDevicePassGuard implements CallPassGuard {

    private final RoomDeviceService devices;

    public RoomDevicePassGuard(RoomDeviceService devices) {
        this.devices = devices;
    }

    @Override
    public boolean admits(String identity, String roomName) {
        return devices.admits(identity, roomName);
    }
}
