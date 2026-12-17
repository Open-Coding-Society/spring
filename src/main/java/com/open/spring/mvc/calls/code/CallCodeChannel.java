package com.open.spring.mvc.calls.code;

import java.time.Duration;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.kit.CallRelayChannel;
import com.open.spring.mvc.calls.kit.CallRelayPost;
import com.open.spring.mvc.person.Person;

/**
 * The relay's code channel: a snapshot {language, title, line, text} whenever the shared code changes,
 * at most calls.relay.code-per-second (the page waits a second after the last keystroke first). Drawn
 * on the room TV. Spring keeps the latest for late joiners (CallCodeSnapshots).
 */
@Component
public class CallCodeChannel implements CallRelayChannel {

    /** Room for the snapshot's other fields around the code. */
    static final int ENVELOPE_BYTES = 1024;

    private final CallCodeSnapshots snapshots;
    private final CallCodeSettings settings;
    private final CallsProperties properties;

    public CallCodeChannel(CallCodeSnapshots snapshots, CallCodeSettings settings, CallsProperties properties,
            CallPolicySettings policy) {
        this.snapshots = snapshots;
        this.settings = settings;
        this.properties = properties;
    }

    @Override
    public String name() {
        return "code";
    }

    @Override
    public boolean allows(Person person, CallRoomEntity room) {
        return true;
    }

    @Override
    public int maxBytes() {
        // JSON escapes can double the code's size (a newline is \n); the code's own size is checked on its own.
        return settings.getMaxBytes() * 2 + ENVELOPE_BYTES;
    }

    @Override
    public Duration minInterval() {
        return Duration.ofMillis(1000L / Math.max(1, properties.getRelay().getCodePerSecond()));
    }

    @Override
    public boolean drawnOnTv() {
        return true;
    }

    @Override
    public Optional<JsonNode> onPost(CallRelayPost post) {
        return Optional.of(snapshots.accept(post));
    }
}
