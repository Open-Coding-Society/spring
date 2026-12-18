package com.open.spring.mvc.calls.code;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRelayPost;
import com.open.spring.mvc.calls.lifecycle.CallEnded;

/**
 * Board in the room: the summary of the team's board a call shows on its TV (column names, their card counts and
 * up to calls.board.tv-cards card titles each), kept per call for late joiners and the TV's feed, gone when the
 * call ends. Only names, counts and titles are kept: anything else in a post is dropped, so no assignee or avatar
 * ever reaches a TV.
 */
@Service
public class CallBoards {

    record Column(String name, int count, List<String> titles) {
    }

    record Board(String title, List<Column> columns, String by) {
    }

    static final int MOST_COLUMNS = 10;
    static final int NAME_LENGTH = 60;
    static final int TITLE_LENGTH = 120;
    static final int MOST_CARDS = 9999;

    private final CallDirectory directory;
    private final CallBoardSettings settings;
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, Board> byRoom = new ConcurrentHashMap<>();

    public CallBoards(CallDirectory directory, CallBoardSettings settings) {
        this.directory = directory;
        this.settings = settings;
    }

    /** A post to the board channel: {title, columns: [{name, count, titles}]}, or {stopped: true}. */
    JsonNode accept(CallRelayPost post) {
        JsonNode payload = post.payload();
        String room = post.room().getRoomName();
        if (payload.path("stopped").asBoolean(false)) {
            byRoom.remove(room);
            directory.publish(room);
            return json.valueToTree(Map.of("stopped", true));
        }
        JsonNode columns = payload.path("columns");
        if (!columns.isArray() || columns.isEmpty() || columns.size() > MOST_COLUMNS) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        int cards = Math.max(0, settings.getTvCards());
        List<Column> kept = new ArrayList<>();
        for (JsonNode column : columns) {
            JsonNode titles = column.path("titles");
            int count = column.path("count").asInt(-1);
            if (!column.path("name").isTextual() || count < 0 || count > MOST_CARDS || (!titles.isMissingNode() && !titles.isArray())) {
                throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
            }
            List<String> shown = new ArrayList<>();
            for (JsonNode title : titles.isArray() ? titles : json.createArrayNode()) {
                if (!title.isTextual()) {
                    throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
                }
                if (shown.size() < Math.min(cards, count)) {
                    shown.add(cut(title.asText(), TITLE_LENGTH));
                }
            }
            kept.add(new Column(cut(column.path("name").asText(), NAME_LENGTH), count, List.copyOf(shown)));
        }
        Board board = new Board(cut(payload.path("title").asText(""), TITLE_LENGTH), List.copyOf(kept), post.from());
        byRoom.put(room, board);
        directory.publish(room);
        return json.valueToTree(view(board));
    }

    /** The room state section board: the title and who showed it, so pages know it's on the TV. */
    public Optional<Object> stateFor(CallRoomEntity room) {
        Board board = byRoom.get(room.getRoomName());
        return board == null ? Optional.empty() : Optional.of(Map.of("title", board.title(), "by", board.by()));
    }

    /** What the TV shows: the board's title and its columns. No identity. */
    public Optional<Map<String, Object>> forTv(String roomName) {
        return Optional.ofNullable(byRoom.get(roomName)).map(CallBoards::view);
    }

    @EventListener
    public void ended(CallEnded event) {
        byRoom.remove(event.room().getRoomName());
    }

    private static Map<String, Object> view(Board board) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("title", board.title());
        List<Map<String, Object>> columns = new ArrayList<>();
        for (Column column : board.columns()) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("name", column.name());
            one.put("count", column.count());
            one.put("titles", column.titles());
            columns.add(one);
        }
        view.put("columns", columns);
        return view;
    }

    private static String cut(String text, int length) {
        return text.length() > length ? text.substring(0, length) : text;
    }
}
