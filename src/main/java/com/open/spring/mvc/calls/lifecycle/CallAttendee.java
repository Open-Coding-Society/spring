package com.open.spring.mvc.calls.lifecycle;

import java.util.List;

/**
 * Someone who was in a call: their uid, their name now, the roles the safety rules name, each stretch
 * they were connected (a listener can work out, say, the minutes a mentor was in while a teacher also
 * was), and their whole minutes in the call.
 */
public record CallAttendee(String uid, String name, List<String> roles, List<CallInterval> intervals, long minutes) {

    public CallAttendee {
        roles = roles == null ? List.of() : List.copyOf(roles);
        intervals = intervals == null ? List.of() : List.copyOf(intervals);
    }
}
