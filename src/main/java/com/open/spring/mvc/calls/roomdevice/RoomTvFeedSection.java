package com.open.spring.mvc.calls.roomdevice;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;

/**
 * The room TV's own facts in its feed ("tv"): the room's group id or course (the board matches events by
 * them, never by name), the school's timezone (the clock and the board read in it), when to reload
 * (03:45 school time, a fresh page every morning), how often to poll, how many people are in the call
 * (a count, never names) and when it started and ended.
 */
@Component
public class RoomTvFeedSection implements CallDisplayFeedSection {

    static final LocalTime RELOAD_AT = LocalTime.of(3, 45);

    private final CallsProperties properties;
    private final CallPresence presence;

    public RoomTvFeedSection(CallsProperties properties, CallPresence presence) {
        this.properties = properties;
        this.presence = presence;
    }

    @Override
    public String name() {
        return "tv";
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        ZoneId zone = properties.schoolZone();
        Map<String, Object> tv = new LinkedHashMap<>();
        tv.put("groupId", room.getContextType() == CallContextType.GROUP ? groupId(room.getContextKey()) : null);
        tv.put("course", room.getContextType() == CallContextType.COURSE ? room.getContextKey() : null);
        tv.put("schoolTimezone", zone.getId());
        tv.put("reloadAt", nextReload(now, zone).toString());
        tv.put("pollSeconds", properties.getFeed().getMinPollSeconds());
        tv.put("peopleCount", presence.present(room.getRoomName()).size());
        tv.put("startedAt", room.getStartedAt() == null ? null : room.getStartedAt().toString());
        tv.put("endedAt", room.getEndedAt() == null ? null : room.getEndedAt().toString());
        return Optional.of(tv);
    }

    /** The next 03:45 in the school's timezone after now. */
    static Instant nextReload(Instant now, ZoneId zone) {
        ZonedDateTime here = now.atZone(zone);
        ZonedDateTime next = here.toLocalDate().atTime(RELOAD_AT).atZone(zone);
        if (!next.isAfter(here)) {
            next = here.toLocalDate().plusDays(1).atTime(RELOAD_AT).atZone(zone);
        }
        return next.toInstant();
    }

    private static Long groupId(String key) {
        try {
            return key == null ? null : Long.valueOf(key);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
