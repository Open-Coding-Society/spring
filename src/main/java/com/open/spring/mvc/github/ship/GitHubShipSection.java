package com.open.spring.mvc.github.ship;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/**
 * The room envelope's "ship" section while a team's call is watched for ship moments (GitHubShipWatcher):
 * {seq, holdSeconds, banner: {kind, count, number, title, url, branch, state, at}, events: the last five}. seq
 * goes up once per banner, so a page shows each banner once; a page that joins later reads the moments for
 * its minutes. No GitHub login is in it.
 */
@Component
public class GitHubShipSection implements CallRoomStateSection {

    private final GitHubShipWatcher watcher;

    public GitHubShipSection(GitHubShipWatcher watcher) {
        this.watcher = watcher;
    }

    @Override
    public String name() {
        return "ship";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return room == null ? Optional.empty() : watcher.stateOf(room.getRoomName()).map(state -> state);
    }
}
