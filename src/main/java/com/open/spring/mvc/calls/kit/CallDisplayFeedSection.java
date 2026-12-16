package com.open.spring.mvc.calls.kit;

import java.time.Instant;
import java.util.Optional;

import com.open.spring.mvc.calls.CallRoomEntity;

/**
 * One feature's key in a paired TV's feed (POST /api/calls/displays/feed). A TV on a classroom wall
 * is seen by anyone in the room, so a section holds only what may show there: no student's name unless
 * supervisorPresent, no private reasons, no emails.
 */
public interface CallDisplayFeedSection {

    /** The section's key in the feed's sections. */
    String name();

    /** What the TV paired to this room shows from this feature now; empty leaves the key out. */
    Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent);

    /** The most bytes of JSON this section may take in a feed; a larger one is left out and logged. */
    default int maxFeedBytes() {
        return 4096;
    }
}
