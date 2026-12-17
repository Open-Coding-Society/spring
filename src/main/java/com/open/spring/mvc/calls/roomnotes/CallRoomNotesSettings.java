package com.open.spring.mvc.calls.roomnotes;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Data;

/**
 * calls.notes.*: the room TV takes notes. Off until a school turns it on (docs/calls-room-notes.md).
 * While notes run every page in the call says so; a presenter's screen is in them only after their OK.
 */
@Data
@Component
@ConfigurationProperties(prefix = "calls.notes")
public class CallRoomNotesSettings {

    /** Whether moderators may start notes. */
    private boolean enabled = false;

    /** How many days a saved record is kept; the night's purge removes older ones. */
    private int retentionDays = 14;

    /** The most stills one record may have. */
    private int maxStills = 40;

    /** How often the teacher's page takes a still of a shared screen that changed, in seconds. */
    private int stillSeconds = 20;
}
