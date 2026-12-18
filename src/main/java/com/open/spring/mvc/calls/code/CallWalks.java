package com.open.spring.mvc.calls.code;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.security.CallRateLimits;
import com.open.spring.mvc.calls.sharing.CallSeats;
import com.open.spring.mvc.github.GitHubLink;
import com.open.spring.mvc.github.GitHubLinkRules;
import com.open.spring.mvc.person.Person;

/**
 * The pull request walkthrough's position, one per call, in memory and gone when the call ends: which pull
 * request, who presents, and the file, hunk and line on screen. The first PUT makes its sender the presenter; then
 * only the presenter moves it, or a moderator, who takes over by moving it (403 NOT_PRESENTER for anyone else). At
 * most one move per calls.walk.min-interval-ms in the long run (429 SLOW_DOWN). The pull request is read once per
 * walkthrough (github-kit's cache), so moves never ask GitHub and the TV's window is built from memory.
 */
@Service
public class CallWalks {

    public record WalkRequest(String url, String file, Integer hunk, String line, Boolean reload) {
    }

    /** The room state section walk: small, whatever the pull request's size. */
    public record State(String url, int number, String presenter, String role, String file, int hunk, String line, long seq,
            String headSha) {
    }

    private record Walk(CallPullReads.PullView pull, String presenter, String role, String file, int hunk, String line,
            long seq) {
    }

    static final int TV_LINES = 12;
    static final int TV_LINE_CHARACTERS = 160;
    private static final Pattern LINE = Pattern.compile("[LR][1-9][0-9]{0,6}");

    private final CallSeats seats;
    private final CallDirectory directory;
    private final CallPullReads pulls;
    private final CallGitHubShares shares;
    private final CallRateLimits limits;
    private final CallWalkSettings settings;
    private final Map<String, Walk> byRoom = new ConcurrentHashMap<>();

    public CallWalks(CallSeats seats, CallDirectory directory, CallPullReads pulls, CallGitHubShares shares,
            CallRateLimits limits, CallWalkSettings settings) {
        this.seats = seats;
        this.directory = directory;
        this.pulls = pulls;
        this.shares = shares;
        this.limits = limits;
        this.settings = settings;
    }

    /**
     * PUT /api/calls/{id}/walk {url, file, hunk, line, reload}: starts a walkthrough or moves it. A move never asks
     * GitHub; reload: true reads the same pull request again, for commits pushed since it was opened.
     */
    public State move(Person person, long callId, WalkRequest body) {
        CallSeats.Seat seat = seats.of(person, callId).requireInCall();
        if (body == null || body.url() == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        GitHubLink link = GitHubLinkRules.require(body.url(), "pull");
        String room = seat.roomName();
        Walk current = byRoom.get(room);
        if (current != null && !current.presenter().equals(seat.identity()) && !seat.moderator()) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_PRESENTER");
        }
        Duration wait = limits.take("walk|" + room, Duration.ofMillis(Math.max(1, settings.getMinIntervalMs())), 2);
        if (!wait.isZero()) {
            throw new CallException(HttpStatus.TOO_MANY_REQUESTS, "SLOW_DOWN", CallRateLimits.retryAfterSeconds(wait));
        }
        CallPullReads.PullView pull;
        if (current != null && current.pull().url().equals(link.url()) && !Boolean.TRUE.equals(body.reload())) {
            pull = current.pull();
        } else {
            shares.admit(person, callId);
            pull = pulls.read(link);
        }
        CallPullReads.PullFile file = pull.files().stream().filter(f -> f.path().equals(body.file())).findFirst()
                .orElse(pull.files().isEmpty() ? null : pull.files().get(0));
        int hunks = file == null ? 0 : DiffHunks.parse(file.patch()).size();
        int hunk = body.hunk() == null ? 0 : Math.max(0, Math.min(body.hunk(), Math.max(0, hunks - 1)));
        String line = body.line() != null && LINE.matcher(body.line()).matches() ? body.line() : null;
        Walk next = new Walk(pull, seat.identity(), seat.role(), file == null ? null : file.path(), hunk, line,
                current == null ? 1 : current.seq() + 1);
        byRoom.put(room, next);
        directory.publish(room);
        return stateOf(next);
    }

    /** DELETE /api/calls/{id}/walk: the presenter or a moderator ends the walkthrough. */
    public void end(Person person, long callId) {
        CallSeats.Seat seat = seats.of(person, callId).requireInCall();
        Walk current = byRoom.get(seat.roomName());
        if (current == null) {
            return;
        }
        if (!current.presenter().equals(seat.identity()) && !seat.moderator()) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_PRESENTER");
        }
        byRoom.remove(seat.roomName());
        directory.publish(seat.roomName());
    }

    /** The pull request this room is walking through (for review notes), or empty. */
    Optional<CallPullReads.PullView> pullOf(String roomName) {
        return Optional.ofNullable(byRoom.get(roomName)).map(Walk::pull);
    }

    public Optional<State> stateFor(CallRoomEntity room) {
        return Optional.ofNullable(byRoom.get(room.getRoomName())).map(CallWalks::stateOf);
    }

    /**
     * The TV's hunk: about TV_LINES lines around the selected line (or the hunk's first change), each cut at
     * TV_LINE_CHARACTERS, with the path, +/- figures, the pull request's number and title, and who presents as a
     * role. No login, name or identity.
     */
    public Optional<Map<String, Object>> forTv(String roomName) {
        Walk walk = byRoom.get(roomName);
        if (walk == null) {
            return Optional.empty();
        }
        Map<String, Object> tv = new LinkedHashMap<>();
        tv.put("number", walk.pull().number());
        tv.put("title", walk.pull().title());
        tv.put("role", walk.role());
        tv.put("seq", walk.seq());
        CallPullReads.PullFile file = walk.pull().files().stream().filter(f -> f.path().equals(walk.file())).findFirst().orElse(null);
        if (file == null) {
            return Optional.of(tv);
        }
        tv.put("path", file.path());
        tv.put("status", file.status());
        tv.put("additions", file.additions());
        tv.put("deletions", file.deletions());
        List<DiffHunks.Hunk> hunks = DiffHunks.parse(file.patch());
        if (hunks.isEmpty()) {
            return Optional.of(tv);
        }
        DiffHunks.Hunk hunk = hunks.get(Math.min(walk.hunk(), hunks.size() - 1));
        int selected = DiffHunks.indexOf(hunk, walk.line());
        int focus = selected >= 0 ? selected : firstChange(hunk);
        int size = hunk.lines().size();
        int first = Math.max(0, Math.min(focus - TV_LINES / 2, size - TV_LINES));
        int last = Math.min(size, first + TV_LINES);
        List<Map<String, Object>> lines = new ArrayList<>();
        for (int i = first; i < last; i++) {
            DiffHunks.Line row = hunk.lines().get(i);
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("kind", row.kind());
            line.put("old", row.oldNumber());
            line.put("new", row.newNumber());
            line.put("text", row.text().length() > TV_LINE_CHARACTERS ? row.text().substring(0, TV_LINE_CHARACTERS) : row.text());
            line.put("selected", i == selected);
            lines.add(line);
        }
        tv.put("header", hunk.header());
        tv.put("hunk", walk.hunk());
        tv.put("hunks", hunks.size());
        tv.put("lines", lines);
        tv.put("more", size - last);
        return Optional.of(tv);
    }

    @EventListener
    public void ended(CallEnded event) {
        byRoom.remove(event.room().getRoomName());
    }

    private static int firstChange(DiffHunks.Hunk hunk) {
        for (int i = 0; i < hunk.lines().size(); i++) {
            if (!"context".equals(hunk.lines().get(i).kind())) {
                return i;
            }
        }
        return 0;
    }

    private static State stateOf(Walk walk) {
        return new State(walk.pull().url(), walk.pull().number(), walk.presenter(), walk.role(), walk.file(), walk.hunk(),
                walk.line(), walk.seq(), walk.pull().headSha());
    }
}
