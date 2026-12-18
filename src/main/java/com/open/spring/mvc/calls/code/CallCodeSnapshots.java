package com.open.spring.mvc.calls.code;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallMedia;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRelayPost;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.calls.sharing.CallSeats;
import com.open.spring.mvc.github.GitHubException;
import com.open.spring.mvc.github.GitHubPaths;
import com.open.spring.mvc.github.GitHubRepoRef;
import com.open.spring.mvc.person.Person;

/**
 * The latest code each call is sharing, in memory and gone when the call ends: a late joiner reads it
 * (GET /api/calls/{id}/code), the envelope's code key says who shares, and a paired TV gets about twelve
 * lines around the sharer's line. The code is text: no page and no TV ever runs it.
 */
@Service
public class CallCodeSnapshots {

    /**
     * One snapshot as the call pages read it. first is the number of the text's first line (1 unless the code came
     * from a GitHub link's window), line is a real line number, and source, when the code came by link, names the
     * file at its pinned commit (Code by link's chip).
     */
    public record Snapshot(String from, String role, String language, String title, int line, String text,
            String sentAt, int first, Map<String, Object> source) {
    }

    /** The lines a TV shows around the sharer's line. */
    public static final int TV_LINES = 12;
    /** A TV line is cut here; the page wraps it with a hanging indent. */
    public static final int TV_LINE_CHARACTERS = 160;
    static final int TITLE_LENGTH = 80;
    static final int MOST_LINE = 10_000_000;
    private static final java.util.regex.Pattern SHA = java.util.regex.Pattern.compile("[0-9a-f]{40}");

    private final CallSeats seats;
    private final CallDirectory directory;
    private final CallMedia media;
    private final CallCodeSettings settings;
    private final Clock clock;
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, Snapshot> byRoom = new ConcurrentHashMap<>();

    @Autowired
    public CallCodeSnapshots(CallSeats seats, CallDirectory directory, CallMedia media, CallCodeSettings settings) {
        this(seats, directory, media, settings, Clock.systemUTC());
    }

    public CallCodeSnapshots(CallSeats seats, CallDirectory directory, CallMedia media, CallCodeSettings settings,
            Clock clock) {
        this.seats = seats;
        this.directory = directory;
        this.media = media;
        this.settings = settings;
        this.clock = clock;
    }

    /**
     * A post to the code channel: {language, title, line, text}, and first and source for code shared by a GitHub
     * link (a source that doesn't check out is dropped, so the code still shares as plain text). 400 invalid_body without text, 413
     * TOO_LARGE past calls.code.max-bytes. The new snapshot replaces the last, whoever shared it.
     */
    JsonNode accept(CallRelayPost post) {
        JsonNode payload = post.payload();
        JsonNode text = payload.path("text");
        if (!text.isTextual()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        if (text.asText().getBytes(StandardCharsets.UTF_8).length > settings.getMaxBytes()) {
            throw new CallException(HttpStatus.PAYLOAD_TOO_LARGE, "TOO_LARGE");
        }
        String language = payload.path("language").asText("");
        String title = payload.path("title").asText("");
        int first = Math.max(1, Math.min(MOST_LINE, payload.path("first").asInt(1)));
        Snapshot snapshot = new Snapshot(post.from(), roleOf(post.sender()),
                language.length() > 32 ? language.substring(0, 32) : language,
                title.length() > TITLE_LENGTH ? title.substring(0, TITLE_LENGTH) : title,
                Math.max(first, payload.path("line").asInt(first)), text.asText(), clock.instant().toString(), first,
                sourceOf(payload.path("source")));
        String room = post.room().getRoomName();
        Snapshot before = byRoom.put(room, snapshot);
        if (before == null || !before.from().equals(snapshot.from()) || !before.language().equals(snapshot.language())
                || !before.title().equals(snapshot.title())) {
            directory.publish(room);
        }
        return json.valueToTree(snapshot);
    }

    /** The latest snapshot, for anyone who may join the call. */
    public Optional<Snapshot> current(Person person, long callId) {
        return Optional.ofNullable(byRoom.get(seats.of(person, callId).roomName()));
    }

    /** Stop sharing: the sharer or a moderator. Every page and the TV drop the code. */
    public void stop(Person person, long callId) {
        CallSeats.Seat seat = seats.of(person, callId);
        Snapshot current = byRoom.get(seat.roomName());
        if (current == null) {
            return;
        }
        if (!seat.moderator() && !seat.identity().equals(current.from())) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ALLOWED");
        }
        byRoom.remove(seat.roomName());
        directory.publish(seat.roomName());
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("channel", "code");
        message.put("from", seat.identity());
        message.put("data", Map.of("stopped", true));
        message.put("sentAt", clock.instant().toString());
        media.relay(seat.roomName(), message, null, true);
    }

    /** The envelope's code key: who shares, in what language, under what title. */
    public Optional<Object> stateFor(CallRoomEntity room) {
        Snapshot snapshot = byRoom.get(room.getRoomName());
        if (snapshot == null) {
            return Optional.empty();
        }
        return Optional.of(Map.of("identity", snapshot.from(), "language", snapshot.language(), "title", snapshot.title()));
    }

    /**
     * A TV's window: TV_LINES lines with the sharer's line in the middle, each cut at TV_LINE_CHARACTERS,
     * the first line's number, the total, and the sharer's role. No name and no identity.
     */
    public Optional<Map<String, Object>> forTv(String roomName) {
        Snapshot snapshot = byRoom.get(roomName);
        if (snapshot == null) {
            return Optional.empty();
        }
        String[] all = snapshot.text().split("\n", -1);
        // Positions in the text; first turns them into the file's real line numbers.
        int line = Math.min(Math.max(1, snapshot.line() - snapshot.first() + 1), all.length);
        int first = Math.max(1, Math.min(line - TV_LINES / 2, all.length - TV_LINES + 1));
        int last = Math.min(all.length, first + TV_LINES - 1);
        List<String> lines = new ArrayList<>();
        for (int n = first; n <= last; n++) {
            String text = all[n - 1];
            lines.add(text.length() > TV_LINE_CHARACTERS ? text.substring(0, TV_LINE_CHARACTERS) : text);
        }
        int offset = snapshot.first() - 1;
        Map<String, Object> tv = new LinkedHashMap<>();
        tv.put("lines", lines);
        tv.put("first", first + offset);
        tv.put("line", line + offset);
        tv.put("total", all.length + offset);
        tv.put("language", snapshot.language());
        tv.put("title", snapshot.title());
        tv.put("role", snapshot.role());
        tv.put("sentAt", snapshot.sentAt());
        if (snapshot.source() != null) {
            // The TV's chip: the repo's name without its owner (an owner can be a person's login), never a link.
            Map<String, Object> chip = new LinkedHashMap<>();
            String repo = String.valueOf(snapshot.source().get("repo"));
            chip.put("repo", repo.substring(repo.indexOf('/') + 1));
            chip.put("path", snapshot.source().get("path"));
            chip.put("startLine", snapshot.source().get("startLine"));
            chip.put("endLine", snapshot.source().get("endLine"));
            chip.put("sha", String.valueOf(snapshot.source().get("sha")).substring(0, 7));
            tv.put("source", chip);
        }
        return Optional.of(tv);
    }

    /**
     * A GitHub link's file, checked part by part, with its permalink rebuilt from those parts; null when any part
     * isn't one (the page's chip then just isn't drawn).
     */
    static Map<String, Object> sourceOf(JsonNode source) {
        if (source == null || !source.isObject()) {
            return null;
        }
        String repo = source.path("repo").asText("");
        String path = source.path("path").asText("");
        String sha = source.path("sha").asText("");
        if (!GitHubRepoRef.isRepo(repo) || !SHA.matcher(sha).matches() || path.length() > 1024) {
            return null;
        }
        try {
            GitHubPaths.filePath(path);
        } catch (GitHubException e) {
            return null;
        }
        Integer start = lineOf(source.path("startLine"));
        Integer end = start == null ? null : lineOf(source.path("endLine"));
        if (end != null && end < start) {
            end = start;
        }
        Map<String, Object> checked = new LinkedHashMap<>();
        checked.put("repo", repo);
        checked.put("path", path);
        checked.put("sha", sha);
        checked.put("startLine", start);
        checked.put("endLine", end == null ? start : end);
        checked.put("permalink", "https://github.com/" + repo + "/blob/" + sha + "/" + path
                + (start == null ? "" : "#L" + start + (end != null && end > start ? "-L" + end : "")));
        return checked;
    }

    private static Integer lineOf(JsonNode node) {
        return node.isInt() && node.asInt() >= 1 && node.asInt() <= MOST_LINE ? node.asInt() : null;
    }

    @EventListener
    public void ended(CallEnded event) {
        byRoom.remove(event.room().getRoomName());
    }

    private static String roleOf(Person person) {
        if (CallRoles.isStaff(person)) {
            return "teacher";
        }
        return CallRoles.isMentor(person) ? "mentor" : "student";
    }
}
