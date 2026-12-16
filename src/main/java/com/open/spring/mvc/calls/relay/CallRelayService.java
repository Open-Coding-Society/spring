package com.open.spring.mvc.calls.relay;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallMedia;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.kit.CallKit;
import com.open.spring.mvc.calls.kit.CallRelayChannel;
import com.open.spring.mvc.calls.kit.CallRelayPost;
import com.open.spring.mvc.calls.security.CallRateLimits;
import com.open.spring.mvc.person.Person;

/**
 * POST /api/calls/relay: an app message from a page to the others in its call, re-sent by Spring as
 * {channel, from, data, sentAt}. Under Galène it goes as a usermessage of kind ocs-relay from Spring's
 * moderator (into the room's screen subgroup too for a channel a TV draws); under the mesh as an inbox
 * frame {type: "relay", ...}. Either way to everyone in the call, the sender included, or only to the
 * connections of to.
 */
@Service
public class CallRelayService {

    /** How many posts a person may send to one channel at once before the channel's interval applies. */
    static final int BURST = 2;

    private final CallRoomService rooms;
    private final CallPresence presence;
    private final CallTokenService tokens;
    private final CallMedia media;
    private final CallKit kit;
    private final CallRateLimits limits;
    private final Clock clock;
    private final ObjectMapper json = new ObjectMapper();

    @Autowired
    public CallRelayService(CallRoomService rooms, CallPresence presence, CallTokenService tokens, CallMedia media,
            CallKit kit, CallRateLimits limits) {
        this(rooms, presence, tokens, media, kit, limits, Clock.systemUTC());
    }

    public CallRelayService(CallRoomService rooms, CallPresence presence, CallTokenService tokens, CallMedia media,
            CallKit kit, CallRateLimits limits, Clock clock) {
        this.rooms = rooms;
        this.presence = presence;
        this.tokens = tokens;
        this.media = media;
        this.kit = kit;
        this.limits = limits;
        this.clock = clock;
    }

    /**
     * Checks and sends one post. 400 invalid_body without a call or a channel; 404 UNKNOWN_CHANNEL,
     * CALL_NOT_FOUND, or PARTICIPANT_NOT_FOUND when to isn't in the call; 403 NOT_A_MEMBER, NOT_IN_CALL
     * (not connected to it), or NOT_ALLOWED (the channel's rule); 413 TOO_LARGE; 429 SLOW_DOWN with
     * Retry-After; 503 MEDIA_UNAVAILABLE when the call's media didn't take it.
     */
    public void post(Person sender, Long callId, String channelName, JsonNode payload, String to) {
        if (callId == null || channelName == null || channelName.isBlank()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        CallRelayChannel channel = kit.channel(channelName)
                .orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "UNKNOWN_CHANNEL"));
        CallRoomEntity room = rooms.find(sender, callId);
        String roomName = room.getRoomName();
        String from = tokens.participant(sender).identity();
        if (!presence.isPresent(roomName, from)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_IN_CALL");
        }
        if (!channel.allows(sender, room)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ALLOWED");
        }
        JsonNode data = payload == null ? NullNode.getInstance() : payload;
        if (sizeOf(data) > channel.maxBytes()) {
            throw new CallException(HttpStatus.PAYLOAD_TOO_LARGE, "TOO_LARGE");
        }
        if (to != null && !presence.isPresent(roomName, to)) {
            throw new CallException(HttpStatus.NOT_FOUND, "PARTICIPANT_NOT_FOUND");
        }
        Duration wait = limits.take("relay|" + channel.name() + "|" + from, channel.minInterval(), BURST);
        if (!wait.isZero()) {
            throw new CallException(HttpStatus.TOO_MANY_REQUESTS, "SLOW_DOWN", CallRateLimits.retryAfterSeconds(wait));
        }
        Optional<JsonNode> delivered = channel.onPost(new CallRelayPost(sender, room, from, channel.name(), data, to));
        if (delivered.isEmpty()) {
            return;
        }
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("channel", channel.name());
        message.put("from", from);
        message.put("data", delivered.get());
        message.put("sentAt", clock.instant().toString());
        if (!media.relay(roomName, message, to, channel.drawnOnTv())) {
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE");
        }
    }

    private int sizeOf(JsonNode data) {
        try {
            return json.writeValueAsString(data).getBytes(StandardCharsets.UTF_8).length;
        } catch (JsonProcessingException e) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
    }
}
