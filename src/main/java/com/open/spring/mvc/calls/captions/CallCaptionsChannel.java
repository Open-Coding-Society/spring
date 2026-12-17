package com.open.spring.mvc.calls.captions;

import java.time.Duration;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.kit.CallRelayChannel;
import com.open.spring.mvc.calls.kit.CallRelayPost;
import com.open.spring.mvc.person.Person;

/**
 * The relay's captions channel: the page of the moderator who ticked "Show captions on the TV" forwards
 * each caption line it hears from Galène, {text}, so the room TV can show it. Only that page may post,
 * at most four lines a second, each at most 300 characters. Drawn on the TV; Spring passes the line on
 * and keeps nothing.
 */
@Component
public class CallCaptionsChannel implements CallRelayChannel {

    private final CallCaptionsService captions;
    private final CallTokenService tokens;

    public CallCaptionsChannel(CallCaptionsService captions, CallTokenService tokens) {
        this.captions = captions;
        this.tokens = tokens;
    }

    @Override
    public String name() {
        return "captions";
    }

    @Override
    public boolean allows(Person person, CallRoomEntity room) {
        return captions.sendsToTv(room.getRoomName(), tokens.participant(person).identity());
    }

    @Override
    public int maxBytes() {
        // A line's characters can each take six bytes as a JSON escape.
        return CallCaptionsService.MAX_TV_LINE * 6 + 64;
    }

    @Override
    public Duration minInterval() {
        return Duration.ofMillis(250);
    }

    @Override
    public boolean drawnOnTv() {
        return true;
    }

    @Override
    public Optional<JsonNode> onPost(CallRelayPost post) {
        JsonNode text = post.payload().path("text");
        if (!text.isTextual() || text.asText().isBlank() || text.asText().length() > CallCaptionsService.MAX_TV_LINE) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        ObjectNode line = JsonNodeFactory.instance.objectNode();
        line.put("text", text.asText());
        return Optional.of(line);
    }
}
