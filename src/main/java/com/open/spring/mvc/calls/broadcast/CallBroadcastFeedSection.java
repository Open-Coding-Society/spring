package com.open.spring.mvc.calls.broadcast;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;

/**
 * The "broadcast" section of a paired TV's feed: {live: [...]}, every broadcast going to a screen in
 * the TV's room, each listing the screens it goes to there, so a TV shows only what targets it. The
 * band names a role, never a person; a TV takes a broadcast with media through its watch pass
 * (POST /api/calls/broadcasts/watch). Left out when nothing is going to the room.
 */
@Component
public class CallBroadcastFeedSection implements CallDisplayFeedSection {

    private final CallBroadcastSettings settings;
    private final CallBroadcastService broadcasts;

    public CallBroadcastFeedSection(CallBroadcastSettings settings, CallBroadcastService broadcasts) {
        this.settings = settings;
        this.broadcasts = broadcasts;
    }

    @Override
    public String name() {
        return "broadcast";
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        if (!settings.isEnabled()) {
            return Optional.empty();
        }
        List<CallBroadcastService.OnTv> live = broadcasts.forRoom(room.getRoomName());
        return live.isEmpty() ? Optional.empty() : Optional.of(Map.of("live", live));
    }
}
