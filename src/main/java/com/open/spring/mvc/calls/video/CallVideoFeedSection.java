package com.open.spring.mvc.calls.video;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;

/**
 * The video in a paired TV's feed (sections.video): its id, play state, position and volume, stamped with
 * Spring's time, and who started it as a role. No one's name or identity.
 */
@Component
public class CallVideoFeedSection implements CallDisplayFeedSection {

    private final CallVideoService video;

    public CallVideoFeedSection(CallVideoService video) {
        this.video = video;
    }

    @Override
    public String name() {
        return "video";
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        return video.forTv(room.getRoomName()).map(Object.class::cast);
    }
}
