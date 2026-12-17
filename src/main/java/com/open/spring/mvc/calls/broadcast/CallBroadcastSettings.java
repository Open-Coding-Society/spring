package com.open.spring.mvc.calls.broadcast;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Data;

/**
 * calls.broadcasts.*: a teacher's broadcasts to the school's paired TVs and the student TV station.
 * Everything is off until a school turns it on. A card goes out under either media; a screen, a camera
 * or an encoder needs Galène (calls.media=galene), and an encoder also needs the ingest group, a Galène
 * group of its own under calls.galene.group that accepts H.264 (galene/entrypoint.sh writes it when
 * GALENE_INGEST_GROUP is set; docs/calls-broadcasts.md).
 */
@Data
@Component
@ConfigurationProperties(prefix = "calls.broadcasts")
public class CallBroadcastSettings {

    /** Whether teachers may broadcast to the TVs they paired. */
    private boolean enabled = false;

    /** Whether students in a group with a room may propose a segment for a teacher to approve. */
    private boolean stationEnabled = false;

    /** The most broadcasts live or counting down at once, across the school. */
    private int maxLive = 4;

    /** The longest a teacher's broadcast runs before it ends by itself. */
    private int maxMinutes = 60;

    /** The longest a student segment may ask to run. */
    private int stationMaxMinutes = 10;

    /**
     * The Galène group an encoder sends into over WHIP, named under calls.galene.group (so "ocs-ingest"
     * is Galène's ocs/ocs-ingest). Empty: no encoder source.
     */
    private String ingestGroup = "";

    /** The longest title, and the longest card body, a broadcast may have (they must read across a room). */
    private int titleLength = 40;
    private int cardLength = 90;

    /** A screen, camera or encoder broadcast ends this long after its console stops asking about it. */
    private int sourceGraceSeconds = 30;

    public boolean isIngestEnabled() {
        return ingestGroup != null && !ingestGroup.isBlank();
    }

    /** The ingest group's name, trimmed, or empty when there is none. */
    public String ingestName() {
        return isIngestEnabled() ? ingestGroup.trim() : "";
    }
}
