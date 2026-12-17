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
import com.open.spring.mvc.person.Person;

/**
 * The latest code each call is sharing, in memory and gone when the call ends: a late joiner reads it
 * (GET /api/calls/{id}/code), the envelope's code key says who shares, and a paired TV gets about twelve
 * lines around the sharer's line. The code is text: no page and no TV ever runs it.
 */
@Service
public class CallCodeSnapshots {

    /** One snapshot as the call pages read it. */
    public record Snapshot(String from, String role, String language, String title, int line, String text,
            String sentAt) {
    }

    /** The lines a TV shows around the sharer's line. */
    public static final int TV_LINES = 12;
    /** A TV line is cut here; the page wraps it with a hanging indent. */
    public static final int TV_LINE_CHARACTERS = 160;
    static final int TITLE_LENGTH = 80;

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
     * A post to the code channel: {language, title, line, text}. 400 invalid_body without text, 413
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
        Snapshot snapshot = new Snapshot(post.from(), roleOf(post.sender()),
                language.length() > 32 ? language.substring(0, 32) : language,
                title.length() > TITLE_LENGTH ? title.substring(0, TITLE_LENGTH) : title,
                Math.max(1, payload.path("line").asInt(1)), text.asText(), clock.instant().toString());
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
        int line = Math.min(Math.max(1, snapshot.line()), all.length);
        int first = Math.max(1, Math.min(line - TV_LINES / 2, all.length - TV_LINES + 1));
        int last = Math.min(all.length, first + TV_LINES - 1);
        List<String> lines = new ArrayList<>();
        for (int n = first; n <= last; n++) {
            String text = all[n - 1];
            lines.add(text.length() > TV_LINE_CHARACTERS ? text.substring(0, TV_LINE_CHARACTERS) : text);
        }
        Map<String, Object> tv = new LinkedHashMap<>();
        tv.put("lines", lines);
        tv.put("first", first);
        tv.put("line", line);
        tv.put("total", all.length);
        tv.put("language", snapshot.language());
        tv.put("title", snapshot.title());
        tv.put("role", snapshot.role());
        tv.put("sentAt", snapshot.sentAt());
        return Optional.of(tv);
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
