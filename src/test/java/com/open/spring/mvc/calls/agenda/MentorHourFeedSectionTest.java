package com.open.spring.mvc.calls.agenda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallState;

/**
 * The classroom TV's corner badge for a mentor hour: whether a teacher is in the call, by role only. It is
 * in the feed only while a board call is live, and it never carries a name.
 */
class MentorHourFeedSectionTest {

    private static final Instant NOW = Instant.parse("2026-12-16T18:00:00Z");
    private final MentorHourFeedSection section = new MentorHourFeedSection();

    private static CallRoomEntity room(String purpose, CallState state) {
        CallRoomEntity room = CallRoomEntity.forContext(CallContextType.GROUP, "12", "ada");
        room.setPurpose(purpose);
        room.setState(state);
        room.setTitle("OCS Comm and Cap");
        return room;
    }

    @Test
    void aLiveBoardCallSaysWhetherATeacherIsHere() {
        assertEquals("mentorHour", section.name());
        assertEquals(Optional.of(Map.of("teacherHere", true)), section.feedFor(room("board", CallState.LIVE), NOW, true));
        assertEquals(Optional.of(Map.of("teacherHere", false)), section.feedFor(room("board", CallState.LIVE), NOW, false));
    }

    @Test
    void anyOtherCallOrAnIdleRoomLeavesTheKeyOut() {
        assertEquals(Optional.empty(), section.feedFor(room("meeting", CallState.LIVE), NOW, true));
        assertEquals(Optional.empty(), section.feedFor(room("board", CallState.IDLE), NOW, true));
        assertEquals(Optional.empty(), section.feedFor(null, NOW, true));
    }

    @Test
    void theBadgeNeverNamesAnyone() throws Exception {
        String json = new ObjectMapper().writeValueAsString(section.feedFor(room("board", CallState.LIVE), NOW, true).get());

        assertEquals("{\"teacherHere\":true}", json);
        assertFalse(json.contains("OCS Comm and Cap"));
    }
}
