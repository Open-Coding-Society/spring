package com.open.spring.mvc.calls.captions;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;

/**
 * Captions in a paired TV's feed (sections.captions): {on, language} while a moderator shows them on
 * the TV. The lines themselves reach the TV over the relay's captions channel, never through Spring's
 * storage or this feed.
 */
@Component
public class CallCaptionsFeedSection implements CallDisplayFeedSection {

    private final CallCaptionsService captions;

    public CallCaptionsFeedSection(CallCaptionsService captions) {
        this.captions = captions;
    }

    @Override
    public String name() {
        return "captions";
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        return captions.forTv(room.getRoomName()).map(Object.class::cast);
    }
}
