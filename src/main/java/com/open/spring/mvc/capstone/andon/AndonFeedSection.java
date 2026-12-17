package com.open.spring.mvc.capstone.andon;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;

/**
 * A classroom TV's "andon": its course's teams and their lights (AndonService.feedFor), for the pulse board. A
 * course room only; a team room's TV and a call between two people have none.
 */
@Component
public class AndonFeedSection implements CallDisplayFeedSection {

    private final AndonService andon;

    public AndonFeedSection(AndonService andon) {
        this.andon = andon;
    }

    @Override
    public String name() {
        return "andon";
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        if (room == null || room.getContextType() != CallContextType.COURSE) {
            return Optional.empty();
        }
        return andon.feedFor(room.getContextKey(), now);
    }
}
