package com.open.spring.mvc.calls.guests;

import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/**
 * The room envelope's "guests" section: each guest speaker in the call, by identity, with the name and
 * organization from their invite and the label the page shows ("Dr. Rao (UCSD)"). Guests have no account,
 * so this is where the call page's Guest badge (person-badge-guest.js) finds them.
 */
@Component
public class CallGuestSection implements CallRoomStateSection {

    private final CallGuestSpeakers speakers;

    public CallGuestSection(CallGuestSpeakers speakers) {
        this.speakers = speakers;
    }

    @Override
    public String name() {
        return "guests";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        Map<String, Object> names = speakers.namesIn(room.getRoomName());
        return names.isEmpty() ? Optional.empty() : Optional.of(names);
    }
}
