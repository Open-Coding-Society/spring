package com.open.spring.mvc.calls.roomdevice;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;
import com.open.spring.mvc.calls.kit.CallFeatureSetting;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/**
 * Where the room device shows: the call's "room-device" section ({live}) for every call page's banner,
 * the TV feed's "room-device" section for the TV's, and the room-device.enabled setting. Nothing while the
 * setting is off.
 */
@Configuration
public class RoomDeviceSections {

    static final String NAME = "room-device";

    @Bean
    public CallRoomStateSection roomDeviceState(RoomDeviceService devices, RoomDeviceProperties settings) {
        return new CallRoomStateSection() {
            @Override
            public String name() {
                return NAME;
            }

            @Override
            public Optional<Object> stateFor(CallRoomEntity room) {
                return settings.isEnabled() ? Optional.of(Map.of("live", devices.isLive(room.getRoomName()))) : Optional.empty();
            }
        };
    }

    @Bean
    public CallDisplayFeedSection roomDeviceFeed(RoomDeviceService devices, RoomDeviceProperties settings) {
        return new CallDisplayFeedSection() {
            @Override
            public String name() {
                return NAME;
            }

            @Override
            public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
                return settings.isEnabled() ? Optional.of(Map.of("live", devices.isLive(room.getRoomName()))) : Optional.empty();
            }
        };
    }

    @Bean
    public CallFeatureSetting roomDeviceEnabled(RoomDeviceProperties settings) {
        return new CallFeatureSetting() {
            @Override
            public String key() {
                return "room-device.enabled";
            }

            @Override
            public Object value() {
                return settings.isEnabled();
            }
        };
    }
}
