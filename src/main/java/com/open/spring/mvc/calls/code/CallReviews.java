package com.open.spring.mvc.calls.code;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRelayPost;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.sharing.CallSeats;

/**
 * Review notes in a pull request walkthrough (relay channel review). A note names a line on the new side of a file
 * in the pull request the room is walking through (R and its number); Spring writes it into the call's chat by its
 * author as [[review|link to the line at headSha]] text, and keeps the walkthrough's latest notes for the room's
 * review section, so every laptop marks the line. Only the author's role is kept beside a note, never a name.
 */
@Component
public class CallReviews {

    static final int MOST_NOTES = 20;
    static final int MOST_CHARACTERS = 280;
    // The review section's budget in the room's state, well under CallReviewSections' maxBytes and the envelope's 16 KB.
    static final int MOST_BYTES = 6144;
    private static final Pattern NEW_LINE = Pattern.compile("R([1-9][0-9]{0,6})");
    private static final String SAFE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~!$&'()*+,;=:@/";

    public record Note(long id, String path, String line, String text, String role) {
    }

    public record Notes(String url, List<Note> notes) {
    }

    private record Kept(String url, List<Note> notes, long next) {
    }

    private final Map<String, Kept> byRoom = new ConcurrentHashMap<>();
    private final ObjectMapper json = new ObjectMapper();
    private final CallWalks walks;
    private final CallSeats seats;
    private final CallDirectory directory;
    private final CallReviewChat chat;

    public CallReviews(CallWalks walks, CallSeats seats, CallDirectory directory, CallReviewChat chat) {
        this.walks = walks;
        this.seats = seats;
        this.directory = directory;
        this.chat = chat;
    }

    /** A note from the relay: checked against the walkthrough, kept, written into the chat, and handed back. */
    public JsonNode accept(CallRelayPost post) {
        CallRoomEntity room = post.room();
        CallPullReads.PullView pull = walks.pullOf(room.getRoomName())
                .orElseThrow(() -> new CallException(HttpStatus.CONFLICT, "WALK_NOT_RUNNING"));
        JsonNode payload = post.payload();
        String path = textOf(payload, "path");
        String line = textOf(payload, "line");
        String words = clean(textOf(payload, "text"));
        Matcher number = line == null ? null : NEW_LINE.matcher(line);
        if (path == null || number == null || !number.matches() || words.isEmpty()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        int lineNumber = Integer.parseInt(number.group(1));
        CallPullReads.PullFile file = pull.files().stream().filter(each -> each.path().equals(path)).findFirst()
                .orElseThrow(() -> new CallException(HttpStatus.BAD_REQUEST, "invalid_body"));
        boolean shown = DiffHunks.parse(file.patch()).stream().flatMap(hunk -> hunk.lines().stream())
                .anyMatch(each -> !"removed".equals(each.kind()) && Integer.valueOf(lineNumber).equals(each.newNumber()));
        if (!shown) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        String role = seats.of(post.sender(), room.getId()).role();
        Kept kept = byRoom.compute(room.getRoomName(), (name, before) -> {
            Kept current = before == null || !before.url().equals(pull.url()) ? new Kept(pull.url(), List.of(), 1) : before;
            List<Note> notes = new ArrayList<>(current.notes());
            notes.add(new Note(current.next(), path, line, words, role));
            while (notes.size() > MOST_NOTES || (notes.size() > 1 && bytesOf(new Notes(current.url(), notes)) > MOST_BYTES)) {
                notes.remove(0);
            }
            return new Kept(current.url(), List.copyOf(notes), current.next() + 1);
        });
        Note note = kept.notes().get(kept.notes().size() - 1);
        directory.publish(room.getRoomName());
        chat.post(room, post.sender(), "[[review|" + permalink(pull.permalinkBase(), path, lineNumber) + "]] " + words);
        return json.valueToTree(note);
    }

    // A section's size as the room's state sends it. Long notes in a many-byte script fill MOST_BYTES before
    // MOST_NOTES; the oldest go first, and each is still in the chat.
    private int bytesOf(Notes notes) {
        try {
            return json.writeValueAsBytes(notes).length;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("review notes could not be written as JSON", e);
        }
    }

    /** The room's review section: this walkthrough's latest notes, oldest first. */
    public Optional<Object> stateFor(CallRoomEntity room) {
        Kept kept = byRoom.get(room.getRoomName());
        Optional<CallPullReads.PullView> pull = walks.pullOf(room.getRoomName());
        if (kept == null || pull.isEmpty() || !pull.get().url().equals(kept.url())) {
            return Optional.empty();
        }
        return Optional.of(new Notes(kept.url(), kept.notes()));
    }

    @EventListener
    public void ended(CallEnded event) {
        byRoom.remove(event.room().getRoomName());
    }

    /** The line at headSha on GitHub, each part of the path percent-encoded, so no | or ] can end the chat marker. */
    static String permalink(String permalinkBase, String path, int line) {
        StringBuilder link = new StringBuilder(permalinkBase).append('/');
        for (byte b : path.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xFF);
            if (b >= 0 && SAFE.indexOf(c) >= 0) {
                link.append(c);
            } else {
                link.append('%').append(String.format("%02X", b & 0xFF));
            }
        }
        return link.append("#L").append(line).toString();
    }

    // One line of words: control characters and runs of spaces become one space, cut at MOST_CHARACTERS.
    private static String clean(String text) {
        if (text == null) {
            return "";
        }
        String flat = text.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        int end = flat.offsetByCodePoints(0, Math.min(MOST_CHARACTERS, flat.codePointCount(0, flat.length())));
        return flat.substring(0, end).trim();
    }

    private static String textOf(JsonNode payload, String field) {
        JsonNode value = payload == null ? null : payload.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }
}
