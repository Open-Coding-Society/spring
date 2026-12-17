package com.open.spring.mvc.calls.guests;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * The guest settings (calls.guests.*): the outside line for guest speakers and Silent Demo Night's door
 * codes. Both are off by default; a school turns one on once it has decided who outside the school may be
 * seen and heard by a class (speakers-enabled) or may watch a booth's shown screens (watch-enabled). The
 * defaults live here, not in application.properties.
 */
@Component
@ConfigurationProperties(prefix = "calls.guests")
public class CallGuestProperties {

    private boolean speakersEnabled = false;
    private int maxInviteMinutes = 90;
    private boolean watchEnabled = false;
    private int maxPerRoom = 50;
    private int codeHours = 4;

    public boolean isSpeakersEnabled() {
        return speakersEnabled;
    }

    public void setSpeakersEnabled(boolean speakersEnabled) {
        this.speakersEnabled = speakersEnabled;
    }

    /** The longest talk an invite may be for. */
    public int getMaxInviteMinutes() {
        return maxInviteMinutes;
    }

    public void setMaxInviteMinutes(int maxInviteMinutes) {
        this.maxInviteMinutes = Math.max(1, maxInviteMinutes);
    }

    public boolean isWatchEnabled() {
        return watchEnabled;
    }

    public void setWatchEnabled(boolean watchEnabled) {
        this.watchEnabled = watchEnabled;
    }

    /** The most booth guests watching one room at a time. */
    public int getMaxPerRoom() {
        return maxPerRoom;
    }

    public void setMaxPerRoom(int maxPerRoom) {
        this.maxPerRoom = Math.max(0, maxPerRoom);
    }

    /** The longest a door code lasts. */
    public int getCodeHours() {
        return codeHours;
    }

    public void setCodeHours(int codeHours) {
        this.codeHours = Math.max(1, codeHours);
    }
}
