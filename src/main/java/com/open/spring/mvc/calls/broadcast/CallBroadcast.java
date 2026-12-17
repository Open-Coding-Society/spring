package com.open.spring.mvc.calls.broadcast;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One broadcast, counting down, live or just over. Broadcasts live in memory only: when Spring restarts
 * every broadcast ends, and the console says so (docs/calls-broadcasts.md).
 */
final class CallBroadcast {

    enum Kind {
        CARD, SCREEN, CAMERA, ENCODER;

        boolean hasMedia() {
            return this != CARD;
        }
    }

    /** Whose broadcast the TV band says it is: a role, never a person (MASTER-PLAN rule 6). */
    enum Band {
        TEACHER, STUDENT
    }

    enum State {
        COUNTING, LIVE, ENDED, CANCELLED
    }

    /** A card's words: a title and one line under it. */
    record Card(String title, String body) {}

    final String id;
    final Kind kind;
    final Band band;
    final String title;
    final Card card;
    final boolean audio;
    /** Who started it: the teacher, or the teacher who approved a student's segment. */
    final String fromUid;
    /** Whose page sends its media: the teacher, or the student whose segment it is. Null for a card. */
    final String sourceUid;
    /** The screens it goes to, each with the call room it is paired with, as they were when it started. */
    final Map<Long, String> screenRooms;
    final Instant startsAt;
    final Instant endsAt;
    /** Galène's room for its media (tv-<id>, or <ingest group>/tv-<id>); null for a card. */
    final String mediaRoom;
    /** The station request it came from, if a student proposed it. */
    final String requestId;

    /** The WHIP station's identity once an encoder asked for its key. */
    String stationIdentity;
    /** When the page sending its media last asked about it. */
    Instant sourceSeen;
    Instant endedAt;
    String endedBecause;
    boolean cancelled;

    CallBroadcast(String id, Kind kind, Band band, String title, Card card, boolean audio, String fromUid, String sourceUid,
            Map<Long, String> screenRooms, Instant startsAt, Instant endsAt, String mediaRoom, String requestId, Instant now) {
        this.id = id;
        this.kind = kind;
        this.band = band;
        this.title = title;
        this.card = card;
        this.audio = audio;
        this.fromUid = fromUid;
        this.sourceUid = sourceUid;
        this.screenRooms = Collections.unmodifiableMap(new LinkedHashMap<>(screenRooms));
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.mediaRoom = mediaRoom;
        this.requestId = requestId;
        this.sourceSeen = now;
    }

    State state(Instant now) {
        if (cancelled) {
            return State.CANCELLED;
        }
        if (endedAt != null) {
            return State.ENDED;
        }
        return now.isBefore(startsAt) ? State.COUNTING : State.LIVE;
    }

    boolean isOver() {
        return cancelled || endedAt != null;
    }

    boolean goesTo(String roomName) {
        return screenRooms.containsValue(roomName);
    }
}
