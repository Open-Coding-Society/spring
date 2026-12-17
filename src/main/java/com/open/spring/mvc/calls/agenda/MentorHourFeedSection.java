package com.open.spring.mvc.calls.agenda;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallState;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;

/**
 * A paired TV's "mentorHour": {teacherHere} while its room's board call is live, for the corner badge that
 * tells the classroom whether a teacher is in the mentor hour. It names a role, never a person: the TV is
 * seen by anyone in the room.
 */
@Component
public class MentorHourFeedSection implements CallDisplayFeedSection {

    @Override
    public String name() {
        return "mentorHour";
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        if (room == null || room.getState() != CallState.LIVE || !CallAgendaService.BOARD.equals(room.getPurpose())) {
            return Optional.empty();
        }
        return Optional.of(Map.of("teacherHere", supervisorPresent));
    }
}
