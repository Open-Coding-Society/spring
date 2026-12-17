package com.open.spring.mvc.calls.helpline;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;

/**
 * "helpLine" in the feed of a TV paired to a course's room: how many teams wait on that course's help
 * line, who is next and the line itself, by ticket number and team name only. Nothing while no one waits,
 * so the TV's own signage shows instead. A team's room adds nothing.
 */
@Component
public class HelpLineFeedSection implements CallDisplayFeedSection {

    private final HelpLineService service;

    public HelpLineFeedSection(HelpLineService service) {
        this.service = service;
    }

    @Override
    public String name() {
        return "helpLine";
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        if (room.getContextType() != CallContextType.COURSE) {
            return Optional.empty();
        }
        return service.forDisplay(room.getContextKey()).map(Object.class::cast);
    }
}
