package com.open.spring.mvc.calls.guests;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.kit.CallParticipantName;

/**
 * Names a guest speaker in the room envelope by their invite ("Dr. Rao (UCSD)"). A guest has no account,
 * so CallDirectory asks here; the call page's Guest badge (person-badge-guest.js) marks them beside it.
 */
@Component
public class CallGuestNames implements CallParticipantName {

    private final CallGuestSpeakers speakers;

    public CallGuestNames(CallGuestSpeakers speakers) {
        this.speakers = speakers;
    }

    @Override
    public Optional<String> nameOf(String roomName, String identity) {
        return speakers.labelIn(roomName, identity);
    }
}
