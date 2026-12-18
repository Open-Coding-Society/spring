package com.open.spring.mvc.github.ship;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;

/**
 * A classroom (course room) TV's "timelapse" section, once a teacher turned the built-in-public slide on for the
 * class (GitHubTimelapseScreens): {teams: [{team, since, from, weeks, commits, merged}]}, team names and counts
 * only. Read from what GitHubTimelapseService keeps, so a TV poll never waits for GitHub.
 */
@Component
public class GitHubTimelapseFeedSection implements CallDisplayFeedSection {

    private final GitHubTimelapseService timelapses;

    public GitHubTimelapseFeedSection(GitHubTimelapseService timelapses) {
        this.timelapses = timelapses;
    }

    @Override
    public String name() {
        return "timelapse";
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        if (room == null || room.getContextType() != CallContextType.COURSE) {
            return Optional.empty();
        }
        return timelapses.slide(room.getContextKey()).map(slide -> slide);
    }
}
