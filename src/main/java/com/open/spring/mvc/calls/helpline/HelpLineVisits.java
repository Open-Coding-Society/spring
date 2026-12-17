package com.open.spring.mvc.calls.helpline;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The visits open now, in memory: which mentor may be let into which team's call, until when. A restart
 * closes every visit, the safe side; the ticket stays answered in help_request_teams either way.
 */
@Component
public class HelpLineVisits {

    /** One open visit. */
    public record Visit(String mentorUid, long groupId, long ticket, String team, Instant until) {}

    private final Clock clock;
    private final List<Visit> open = new ArrayList<>();

    @Autowired
    public HelpLineVisits() {
        this(Clock.systemUTC());
    }

    public HelpLineVisits(Clock clock) {
        this.clock = clock;
    }

    synchronized void open(String mentorUid, long groupId, Instant until) {
        open(new Visit(mentorUid, groupId, 0, null, until));
    }

    synchronized void open(Visit visit) {
        open.add(visit);
    }

    /** This mentor's visits that have not run out. */
    public synchronized List<Visit> activeFor(String mentorUid) {
        Instant now = clock.instant();
        open.removeIf(visit -> !visit.until().isAfter(now));
        return open.stream().filter(visit -> visit.mentorUid().equals(mentorUid)).toList();
    }

    /** Whether this mentor has a visit open to this group's call now. */
    public boolean allows(String mentorUid, long groupId) {
        return activeFor(mentorUid).stream().anyMatch(visit -> visit.groupId() == groupId);
    }
}
