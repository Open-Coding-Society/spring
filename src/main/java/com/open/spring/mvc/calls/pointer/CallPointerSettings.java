package com.open.spring.mvc.calls.pointer;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Data;

/**
 * calls.pointer.*: the pointer and the ink drawn over a shared screen. The fast frames go over the call's
 * own channel (Galène's usermessage or the mesh's data channel) at per-second at most; only the room TV's
 * copy goes through Spring's relay, at calls.relay.pointer-per-second.
 */
@Data
@Component
@ConfigurationProperties(prefix = "calls.pointer")
public class CallPointerSettings {

    /** The most pointer or ink frames a page sends a second over the call's own channel. */
    private int perSecond = 20;

    /** How long a stroke stays after the pen lifts, in seconds, before it fades away. */
    private int inkSeconds = 4;

    /** The most strokes on one shared screen; the oldest goes first. */
    private int inkMaxStrokes = 24;
}
