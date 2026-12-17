package com.open.spring.mvc.calls.video;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Data;

/**
 * calls.video.*: Play a video on the TV. Off until a school turns it on (docs/calls-video.md): it
 * embeds YouTube's player (youtube-nocookie.com) on the call pages and the room TV.
 */
@Data
@Component
@ConfigurationProperties(prefix = "calls.video")
public class CallVideoSettings {

    /** Whether moderators may play a YouTube video in a call (calls.video.enabled). */
    private boolean enabled = false;

    /** Whether people who don't moderate the call (students, mentors) may start one too (calls.video.students). */
    private boolean students = false;

    /**
     * How many remote presses (play, pause, seek, volume) one person may send a second. Bound from
     * calls.relay.video-per-second, beside the relay's other rates, by CallVideoRate.
     */
    private int perSecond = 2;
}
