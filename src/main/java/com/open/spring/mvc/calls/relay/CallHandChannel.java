package com.open.spring.mvc.calls.relay;

import java.time.Duration;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.kit.CallRelayChannel;
import com.open.spring.mvc.calls.kit.CallRelayPost;
import com.open.spring.mvc.person.Person;

/**
 * The hand relay channel: {action: "raise"} and {action: "lower"} for the sender's own hand,
 * {action: "lower", identity} and {action: "lower-all"} for a moderator. It keeps the room's hands in the
 * order they went up and sends the room envelope again, whose hands list the pages show; nothing else is
 * delivered. A person's hand comes down when they leave the call (CallConnectionService).
 */
@Component
public class CallHandChannel implements CallRelayChannel {

    public static final String NAME = "hand";

    private final CallPresence presence;
    private final CallDirectory directory;
    private final CallsProperties properties;
    private final CallPolicySettings policy;

    public CallHandChannel(CallPresence presence, CallDirectory directory, CallsProperties properties,
            CallPolicySettings policy) {
        this.presence = presence;
        this.directory = directory;
        this.properties = properties;
        this.policy = policy;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public boolean allows(Person person, CallRoomEntity room) {
        return true; // anyone in the call; lowering others' hands is checked per action
    }

    @Override
    public int maxBytes() {
        return 256;
    }

    @Override
    public Duration minInterval() {
        return Duration.ofMillis(1000L / Math.max(1, properties.getRelay().getHandPerSecond()));
    }

    @Override
    public Optional<JsonNode> onPost(CallRelayPost post) {
        String room = post.room().getRoomName();
        String action = post.payload().path("action").asText("");
        boolean moderator = policy.getModeratorRoles().stream().anyMatch(post.sender()::hasRole);
        boolean changed;
        switch (action) {
            case "raise" -> changed = presence.raiseHand(room, post.from());
            case "lower" -> {
                String whose = post.payload().path("identity").asText(post.from());
                if (!whose.equals(post.from()) && !moderator) {
                    throw new CallException(HttpStatus.FORBIDDEN, "NOT_ALLOWED");
                }
                changed = presence.lowerHand(room, whose);
            }
            case "lower-all" -> {
                if (!moderator) {
                    throw new CallException(HttpStatus.FORBIDDEN, "NOT_ALLOWED");
                }
                changed = !presence.lowerAllHands(room).isEmpty();
            }
            default -> throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        if (changed) {
            directory.publish(room);
        }
        return Optional.empty();
    }
}
