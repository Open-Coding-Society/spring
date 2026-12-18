package com.open.spring.mvc.calls.roomdevice;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.kit.CallDisplayRoomPass;

/** Gives a paired TV its room device pass, so the TV page can join its room's call with its camera and mic. */
@Component
public class RoomDeviceRoomPass implements CallDisplayRoomPass {

    private final RoomDeviceService devices;

    public RoomDeviceRoomPass(RoomDeviceService devices) {
        this.devices = devices;
    }

    @Override
    public Optional<CallTokenService.JoinToken> roomPassFor(long screenId, CallRoomEntity room) {
        return devices.presentPass(screenId, room);
    }
}
