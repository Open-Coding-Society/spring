package com.open.spring.mvc.calls.pairing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallsProperties;

/**
 * Moments every TV paired with a room starts together (a broadcast, a countdown). A beat starts after the
 * slowest TV's next feed poll: calls.feed.min-poll-seconds, plus the half second of jitter a TV may add,
 * plus a second to get ready (6.5 s by default). Each feed answers pollAgainAt, a second before the next
 * beat, so every TV asks once more and starts on the same moment. A feature schedules a beat and puts its
 * startsAt in its own feed section.
 */
@Component
public class SyncedBeats {

    /** The most jitter a TV adds to its feed polls. */
    public static final Duration MAX_JITTER = Duration.ofMillis(500);
    /** How long before a beat every TV asks once more. */
    public static final Duration LEAD = Duration.ofSeconds(1);

    private final CallsProperties properties;
    private final Clock clock;
    private final Map<String, TreeSet<Instant>> beats = new HashMap<>();

    @Autowired
    public SyncedBeats(CallsProperties properties) {
        this(properties, Clock.systemUTC());
    }

    public SyncedBeats(CallsProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /** The soonest a beat set now can start with every TV in the room ready for it. */
    public Instant startsAt() {
        return clock.instant().plusSeconds(Math.max(1, properties.getFeed().getMinPollSeconds()))
                .plus(MAX_JITTER).plus(LEAD);
    }

    /** Sets a beat in this room at the soonest moment every TV can start it; returns that moment. */
    public synchronized Instant schedule(String roomName) {
        Instant at = startsAt();
        beats.computeIfAbsent(roomName, room -> new TreeSet<>()).add(at);
        return at;
    }

    /** When a TV in this room should ask again: a second before the room's next beat, if that is still ahead. */
    public synchronized Optional<Instant> pollAgainAt(String roomName, Instant now) {
        TreeSet<Instant> room = beats.get(roomName);
        if (room == null) {
            return Optional.empty();
        }
        room.removeIf(at -> !at.isAfter(now));
        if (room.isEmpty()) {
            beats.remove(roomName);
            return Optional.empty();
        }
        return room.stream().map(at -> at.minus(LEAD)).filter(again -> again.isAfter(now)).findFirst();
    }
}
