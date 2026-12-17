package com.open.spring.mvc.calls.roomdevice;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * calls.room-device.enabled: whether a paired room TV with a camera and microphone may join its room's
 * call as the room itself. Off by default; each paired TV is then turned on by its teacher.
 */
@Component
@ConfigurationProperties(prefix = "calls.room-device")
public class RoomDeviceProperties {

    private boolean enabled = false;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
