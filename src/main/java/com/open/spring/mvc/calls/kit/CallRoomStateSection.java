package com.open.spring.mvc.calls.kit;

import java.util.Optional;

import com.open.spring.mvc.calls.CallRoomEntity;

/**
 * One feature's key in a call's room envelope (CallDirectory), which every page in the call reads.
 * A feature adds a @Component implementing this instead of editing CallDirectory, and calls
 * CallDirectory.publish(roomName) when its state changes. The envelope is at most 16 KB: when it would
 * be larger, sections are left out (the largest first) before anything else, and people never are.
 */
public interface CallRoomStateSection {

    /** The section's key in the envelope. Never one of the envelope's own: v, seq, serverTime, people, hands, watchers, display. */
    String name();

    /** The section's state for this room, as JSON-ready maps, lists and values; empty leaves the key out. */
    Optional<Object> stateFor(CallRoomEntity room);

    /** The most bytes of JSON this section may take; a larger one is left out and logged. */
    default int maxBytes() {
        return 2048;
    }
}
