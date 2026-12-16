package com.open.spring.mvc.calls;

import java.util.Map;
import java.util.Set;

/**
 * What carries a call's video, as the call services see it: Galène (GaleneModerators), or the
 * browsers themselves with Spring passing their connection messages (MeshRelay). calls.media picks
 * one. Either way Spring is the only one that may send someone out or name the room's people, and
 * what it hears about joins and leaves goes to GaleneEvents (CallConnectionService).
 */
public interface CallMedia {

    /**
     * Spring is about to give out a pass for this room: make sure it knows who is in the room, since
     * the safety rules read that. 503 MEDIA_UNAVAILABLE when it can't.
     */
    void ready(String room);

    /** A room Spring thinks is live after a restart: catch up with who is in it, without waiting. */
    void watch(String room);

    /** Sends every connection of this person out of the room with Spring's reason. False when it can't. */
    boolean kick(String room, String identity, String reason);

    /** Sends one connection out of the room with Spring's reason. False when it can't. */
    boolean kickConnection(String room, String connection, String reason);

    /**
     * Hands every page in the room Spring's room envelope (CallDirectory): Galène's group data, or
     * MeshRelay's people frame (the envelope's people only, as before) and room frame. False when it can't.
     */
    boolean publish(String room, Map<String, Object> envelope);

    /** Ends the call: everyone in the room is sent out with ENDED. */
    void end(String room);

    /**
     * Sends an app message (a relay post, CallRelayService) from Spring to every page in the room, or only
     * to the connections of toIdentity when it isn't null. screenToo also sends it into the room's screen
     * subgroup, where TVs watch (Galène; a mesh call has none). False when Spring couldn't send it.
     */
    boolean relay(String room, Map<String, Object> message, String toIdentity, boolean screenToo);

    /** The people with a share-only second connection in the room (mesh); Galène's presenters use the screen subgroup instead. */
    default Set<String> shareOnly(String room) {
        return Set.of();
    }
}
