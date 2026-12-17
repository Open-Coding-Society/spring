package com.open.spring.mvc.calls.sharing;

import java.util.List;

import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomJpaRepository;
import com.open.spring.mvc.calls.CallState;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.person.Person;

/**
 * The live calls someone is in right now: what Share to my call on a lesson's runner offers, so a
 * student shares a runner only into a call they already joined.
 */
@Service
public class CallLiveMine {

    /** One call: its id, title, context and media, for the runner's Share button. */
    public record Mine(long id, String title, String contextType, String media) {
    }

    private final CallRoomJpaRepository rooms;
    private final CallTokenService tokens;
    private final CallPresence presence;
    private final CallsProperties properties;

    public CallLiveMine(CallRoomJpaRepository rooms, CallTokenService tokens, CallPresence presence,
            CallsProperties properties) {
        this.rooms = rooms;
        this.tokens = tokens;
        this.presence = presence;
        this.properties = properties;
    }

    public List<Mine> of(Person person) {
        String identity = tokens.participant(person).identity();
        return rooms.findByState(CallState.LIVE).stream()
                .filter(room -> presence.isPresent(room.getRoomName(), identity))
                .map(room -> new Mine(room.getId(), room.getTitle(), room.getContextType().name(),
                        properties.isMesh() ? CallsProperties.MESH : CallsProperties.GALENE))
                .toList();
    }
}
