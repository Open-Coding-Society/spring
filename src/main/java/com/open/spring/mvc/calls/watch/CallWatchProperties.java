package com.open.spring.mvc.calls.watch;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * The lap screen's settings (calls.watch.*). Students may watch the room TV's shown screens on their own
 * laptops only when students-allowed is true and a teacher opened the lap screen; staff always may. Off
 * by default: a school turns it on once it has decided students may watch each other's shown screens.
 */
@Component
@ConfigurationProperties(prefix = "calls.watch")
public class CallWatchProperties {

    private boolean studentsAllowed = false;
    private int maxPerRoom = 60;

    public boolean isStudentsAllowed() {
        return studentsAllowed;
    }

    public void setStudentsAllowed(boolean studentsAllowed) {
        this.studentsAllowed = studentsAllowed;
    }

    public int getMaxPerRoom() {
        return maxPerRoom;
    }

    public void setMaxPerRoom(int maxPerRoom) {
        this.maxPerRoom = Math.max(0, maxPerRoom);
    }
}
