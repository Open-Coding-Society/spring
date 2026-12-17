package com.open.spring.mvc.calls.code;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;

/** Shared code in a paired TV's feed (sections.code): twelve lines around the sharer's line, with a role. */
@Component
public class CallCodeFeedSection implements CallDisplayFeedSection {

    private final CallCodeSnapshots snapshots;

    public CallCodeFeedSection(CallCodeSnapshots snapshots) {
        this.snapshots = snapshots;
    }

    @Override
    public String name() {
        return "code";
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        return snapshots.forTv(room.getRoomName()).map(Object.class::cast);
    }

    @Override
    public int maxFeedBytes() {
        return 8192;
    }
}
