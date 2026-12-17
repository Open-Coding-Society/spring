package com.open.spring.mvc.calls.roomdevice;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/**
 * GET and PUT /api/calls/displays/{id}/room-device {enabled}: whether this paired TV's camera and mic may
 * join its room's call. The teacher who paired it, or a moderator of its room (403 NOT_YOURS); 404
 * ROOM_DEVICE_OFF while calls.room-device.enabled is off, 404 SCREEN_NOT_FOUND for a TV no longer paired.
 */
@RestController
@RequestMapping("/api/calls/displays")
public class RoomDeviceRestController {

    /** PUT body. */
    public record Change(Boolean enabled) {}

    private final CallApiRestController calls;
    private final RoomDeviceService devices;

    public RoomDeviceRestController(CallApiRestController calls, RoomDeviceService devices) {
        this.calls = calls;
        this.devices = devices;
    }

    @GetMapping("/{id:\\d+}/room-device")
    public RoomDeviceService.State get(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return devices.get(calls.signedIn(authentication, request), id);
    }

    @PutMapping("/{id:\\d+}/room-device")
    public RoomDeviceService.State put(@PathVariable long id, @RequestBody Change change, Authentication authentication,
            HttpServletRequest request) {
        return devices.set(calls.signedIn(authentication, request), id, change != null && Boolean.TRUE.equals(change.enabled()));
    }
}
