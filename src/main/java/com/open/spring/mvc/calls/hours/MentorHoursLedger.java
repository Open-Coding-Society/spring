package com.open.spring.mvc.calls.hours;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.lifecycle.CallAttendee;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.lifecycle.CallInterval;
import com.open.spring.mvc.groups.MentorRules;

/**
 * Writes a pending mentor hour when a call ends: for each mentor in it, the minutes they were connected
 * while at least one supervisor (calls.policy.supervisor-roles) was connected too. Minutes alone with
 * students never count, a minute two teachers shared counts once, and fewer than mentor-hours.min-minutes
 * write nothing. The same on Galene and on the mesh, since both end a call with the same CallEnded.
 */
@Component
public class MentorHoursLedger {

    private static final Logger logger = LoggerFactory.getLogger(MentorHoursLedger.class);

    private final MentorHoursStore store;
    private final MentorHoursProperties properties;
    private final CallPolicySettings policy;

    public MentorHoursLedger(MentorHoursStore store, MentorHoursProperties properties, CallPolicySettings policy) {
        this.store = store;
        this.properties = properties;
        this.policy = policy;
    }

    /** A ledger that cannot write logs and returns: the call has ended either way. */
    @EventListener
    public void onCallEnded(CallEnded ended) {
        try {
            record(ended);
        } catch (RuntimeException e) {
            logger.warn("Could not write the mentor hours of call room {}: {}", ended.room().getId(), e.getMessage());
        }
    }

    private void record(CallEnded ended) {
        Instant end = ended.endedAt();
        List<CallInterval> supervised = merge(ended.attendees().stream()
                .filter(this::isSupervisor)
                .flatMap(attendee -> attendee.intervals().stream())
                .map(interval -> closed(interval, end))
                .toList());
        if (supervised.isEmpty()) {
            return;
        }
        Instant started = ended.startedAt() != null ? ended.startedAt() : supervised.get(0).joinedAt();
        for (CallAttendee attendee : ended.attendees()) {
            if (!MentorRules.isMentorRoles(attendee.roles()) || isSupervisor(attendee)) {
                continue;
            }
            List<CallInterval> mine = merge(attendee.intervals().stream().map(interval -> closed(interval, end)).toList());
            int minutes = (int) (overlapMillis(mine, supervised) / 60_000L);
            if (minutes >= properties.getMinMinutes()) {
                store.insertPending(MentorHour.pending(attendee.uid(), attendee.name(), ended.room().getId(),
                        ended.room().getContextType().name(), ended.room().getContextKey(), ended.room().getTitle(),
                        started, end, minutes, end));
            }
        }
    }

    private boolean isSupervisor(CallAttendee attendee) {
        return attendee.roles().stream().anyMatch(policy.getSupervisorRoles()::contains);
    }

    // A stretch still open when the call ended ends with the call.
    private static CallInterval closed(CallInterval interval, Instant end) {
        return new CallInterval(interval.joinedAt(), interval.leftAt() == null ? end : interval.leftAt());
    }

    // Overlapping stretches (two teachers, two tabs) become one, in order.
    static List<CallInterval> merge(List<CallInterval> intervals) {
        List<CallInterval> sorted = intervals.stream().filter(Objects::nonNull)
                .filter(interval -> interval.leftAt().isAfter(interval.joinedAt()))
                .sorted(Comparator.comparing(CallInterval::joinedAt)).toList();
        List<CallInterval> merged = new ArrayList<>();
        for (CallInterval next : sorted) {
            CallInterval last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && !next.joinedAt().isAfter(last.leftAt())) {
                Instant later = next.leftAt().isAfter(last.leftAt()) ? next.leftAt() : last.leftAt();
                merged.set(merged.size() - 1, new CallInterval(last.joinedAt(), later));
            } else {
                merged.add(next);
            }
        }
        return merged;
    }

    static long overlapMillis(List<CallInterval> a, List<CallInterval> b) {
        long total = 0;
        for (CallInterval x : a) {
            for (CallInterval y : b) {
                Instant from = x.joinedAt().isAfter(y.joinedAt()) ? x.joinedAt() : y.joinedAt();
                Instant to = x.leftAt().isBefore(y.leftAt()) ? x.leftAt() : y.leftAt();
                if (to.isAfter(from)) {
                    total += to.toEpochMilli() - from.toEpochMilli();
                }
            }
        }
        return total;
    }
}
