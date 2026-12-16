package com.open.spring.mvc.calls.kit;

import com.fasterxml.jackson.databind.JsonNode;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.person.Person;

/**
 * One post to POST /api/calls/relay that passed the relay's checks: the sender is in the call, the
 * channel allows them, the payload fits and the rate holds. from is the sender's identity in the call;
 * to is the identity it is for, or null for everyone in the call.
 */
public record CallRelayPost(Person sender, CallRoomEntity room, String from, String channel, JsonNode payload,
        String to) {
}
