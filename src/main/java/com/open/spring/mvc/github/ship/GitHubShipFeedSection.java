package com.open.spring.mvc.github.ship;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;
import com.open.spring.mvc.capstone.andon.CapstoneTeams;
import com.open.spring.mvc.groups.Groups;

/**
 * A paired TV's "ship" section. The team's own call TV gets the call's latest banner ({seq, holdSeconds,
 * banner}) to play at room scale; a classroom (course room) TV gets the teams of its course whose merge showed
 * within calls.github.ship-row-seconds ({rowSeconds, teams: [{team, number, title, at}]}), for the SHIPPED
 * flap on the team's row of the pulse board. Team names, pull request numbers and titles only: never a login.
 */
@Component
public class GitHubShipFeedSection implements CallDisplayFeedSection {

    private final GitHubShipWatcher watcher;
    private final CapstoneTeams teams;

    public GitHubShipFeedSection(GitHubShipWatcher watcher, CapstoneTeams teams) {
        this.watcher = watcher;
        this.teams = teams;
    }

    @Override
    public String name() {
        return "ship";
    }

    @Override
    public Optional<Object> feedFor(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        if (room == null) {
            return Optional.empty();
        }
        if (room.getContextType() == CallContextType.GROUP) {
            return watcher.bannerOf(room.getRoomName()).map(banner -> banner);
        }
        if (room.getContextType() != CallContextType.COURSE) {
            return Optional.empty();
        }
        List<Groups> ofCourse = teams.course(room.getContextKey()).map(teams::ofCourse).orElse(List.of());
        List<Map<String, Object>> rows = watcher.shippedAmong(ofCourse, now);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> feed = new LinkedHashMap<>();
        feed.put("rowSeconds", watcher.rowSeconds());
        feed.put("teams", rows);
        return Optional.of(feed);
    }
}
