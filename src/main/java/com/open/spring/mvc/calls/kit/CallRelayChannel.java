package com.open.spring.mvc.calls.kit;

import java.time.Duration;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.person.Person;

/**
 * A named channel of POST /api/calls/relay {callId, channel, payload, to?}: app messages a page sends
 * to the others in its call (a pointer's position, a code snapshot, a raised hand). Spring re-sends them
 * as itself, so no page needs Galène's message or op permission. A feature adds a @Component per channel.
 * A channel nobody registered answers 404 UNKNOWN_CHANNEL.
 */
public interface CallRelayChannel {

    /** The channel's name in the request, like "pointer". */
    String name();

    /** Whether this person may post here in this room; the relay already checked they are in the call. */
    boolean allows(Person person, CallRoomEntity room);

    /** The largest payload, in bytes of JSON; a larger one answers 413 TOO_LARGE. */
    int maxBytes();

    /** The least time between one person's posts to this channel, on average; faster answers 429 SLOW_DOWN. */
    Duration minInterval();

    /** Whether a room TV draws this channel: under Galène it is also sent into the room's screen subgroup. */
    default boolean drawnOnTv() {
        return false;
    }

    /**
     * What to deliver for this post: by default the payload as sent. A channel that keeps state of its own
     * (the hands list) handles the post here and returns empty, and then nothing is delivered. Throw
     * CallException(400, reason) to refuse a payload.
     */
    default Optional<JsonNode> onPost(CallRelayPost post) {
        return Optional.of(post.payload());
    }
}
