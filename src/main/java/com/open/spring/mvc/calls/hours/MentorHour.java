package com.open.spring.mvc.calls.hours;

import java.time.Instant;

/**
 * One row of mentor_hours: a call a mentor was in while a teacher was connected, the minutes that
 * overlapped, and a teacher's or admin's decision on it.
 */
public record MentorHour(Long id, String mentorUid, String mentorName, long callRoomId, String contextType,
        String contextKey, String roomTitle, Instant startedAt, Instant endedAt, int supervisedMinutes,
        Integer approvedMinutes, Status status, String note, String decidedByUid, String decidedByName,
        Instant decidedAt, Instant createdAt) {

    /** Where an hour is: waiting for staff, counted, or turned down with a note. */
    public enum Status {
        PENDING, APPROVED, REJECTED
    }

    /** A new hour waiting for a decision. */
    public static MentorHour pending(String mentorUid, String mentorName, long callRoomId, String contextType,
            String contextKey, String roomTitle, Instant startedAt, Instant endedAt, int supervisedMinutes,
            Instant createdAt) {
        return new MentorHour(null, mentorUid, mentorName, callRoomId, contextType, contextKey, roomTitle, startedAt,
                endedAt, supervisedMinutes, null, Status.PENDING, null, null, null, null, createdAt);
    }

    /** The minutes this hour counts for: the approved ones once approved, else none. */
    public int countedMinutes() {
        return status == Status.APPROVED && approvedMinutes != null ? approvedMinutes : 0;
    }
}
