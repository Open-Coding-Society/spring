package com.open.spring.mvc.calls.pointer;

import java.time.Duration;
import java.util.Optional;

import org.springframework.http.HttpStatus;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.kit.CallRelayChannel;
import com.open.spring.mvc.calls.kit.CallRelayPost;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

/**
 * The room TV's copy of a pointer (channel pointer) or of the ink (channel ink): the page coalesces its
 * fast frames to at most calls.relay.pointer-per-second posts here, which Spring sends to the call and
 * into the TV's screen subgroup. Also the fallback for a page whose own channel isn't open yet. While
 * pointers are muted only moderators may post; {clear: true} on the ink is a moderator's alone.
 */
public class CallPointerChannel implements CallRelayChannel {

    /** A TV copy: a few points, or a stroke's new points since the last copy, split over ticks when larger. */
    public static final int MAX_BYTES = 512;

    private final String name;
    private final CallPointerService pointers;
    private final CallsProperties properties;
    private final CallPolicySettings policy;

    public CallPointerChannel(String name, CallPointerService pointers, CallsProperties properties,
            CallPolicySettings policy) {
        this.name = name;
        this.pointers = pointers;
        this.properties = properties;
        this.policy = policy;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public boolean allows(Person person, CallRoomEntity room) {
        return !pointers.isMuted(room.getRoomName()) || isModerator(person);
    }

    @Override
    public int maxBytes() {
        return MAX_BYTES;
    }

    @Override
    public Duration minInterval() {
        return Duration.ofMillis(1000L / Math.max(1, properties.getRelay().getPointerPerSecond()));
    }

    @Override
    public boolean drawnOnTv() {
        return true;
    }

    /**
     * The copy as sent, with the sender's role put in by Spring ("teacher", "mentor" or "student"): the
     * TV labels a pointer or a stroke with it, and a page can't claim another.
     */
    @Override
    public Optional<JsonNode> onPost(CallRelayPost post) {
        if (post.payload().path("clear").asBoolean(false) && !isModerator(post.sender())) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ALLOWED");
        }
        if (!post.payload().isObject()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        ObjectNode copy = ((ObjectNode) post.payload()).deepCopy();
        copy.put("role", roleOf(post.sender()));
        return Optional.of(copy);
    }

    private static String roleOf(Person person) {
        if (CallRoles.isStaff(person)) {
            return "teacher";
        }
        return CallRoles.isMentor(person) ? "mentor" : "student";
    }

    private boolean isModerator(Person person) {
        return policy.getModeratorRoles().stream().anyMatch(person::hasRole);
    }
}
