package com.open.spring.mvc.calls.roomnotes;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The notes records and their stills, read and written with plain SQL that runs on SQLite and MySQL. */
@Component
public class CallRoomNotesStore {

    /** A saved record, without its stills' bytes. */
    public record Record(long id, long callRoomId, String title, String savedBy, long createdAt, int stills,
            String markdown) {
    }

    /** One still to save, or one read back. */
    public record Still(int position, long takenAt, String mime, byte[] image) {
    }

    private final JdbcTemplate jdbc;

    public CallRoomNotesStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public long save(long callRoomId, String title, String savedBy, long createdAt, String markdown, List<Still> stills) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("INSERT INTO " + CallRoomNotesTableInitializer.NOTES
                    + " (call_room_id, title, saved_by, created_at, stills, markdown) VALUES (?, ?, ?, ?, ?, ?)",
                    new String[] {"id"});
            statement.setLong(1, callRoomId);
            statement.setString(2, title);
            statement.setString(3, savedBy);
            statement.setLong(4, createdAt);
            statement.setInt(5, stills.size());
            statement.setString(6, markdown);
            return statement;
        }, key);
        long id = key.getKey().longValue();
        for (Still still : stills) {
            jdbc.update("INSERT INTO " + CallRoomNotesTableInitializer.STILLS
                    + " (note_id, position, taken_at, mime, image) VALUES (?, ?, ?, ?, ?)",
                    id, still.position(), still.takenAt(), still.mime(), still.image());
        }
        return id;
    }

    public Optional<Record> find(long id) {
        return jdbc.query("SELECT id, call_room_id, title, saved_by, created_at, stills, markdown FROM "
                + CallRoomNotesTableInitializer.NOTES + " WHERE id = ?",
                (row, n) -> new Record(row.getLong(1), row.getLong(2), row.getString(3), row.getString(4),
                        row.getLong(5), row.getInt(6), row.getString(7)), id).stream().findFirst();
    }

    public Optional<Still> still(long noteId, int position) {
        return jdbc.query("SELECT position, taken_at, mime, image FROM " + CallRoomNotesTableInitializer.STILLS
                + " WHERE note_id = ? AND position = ?",
                (row, n) -> new Still(row.getInt(1), row.getLong(2), row.getString(3), row.getBytes(4)), noteId, position)
                .stream().findFirst();
    }

    @Transactional
    public void delete(long id) {
        jdbc.update("DELETE FROM " + CallRoomNotesTableInitializer.STILLS + " WHERE note_id = ?", id);
        jdbc.update("DELETE FROM " + CallRoomNotesTableInitializer.NOTES + " WHERE id = ?", id);
    }

    /** Removes every record made before this time (epoch milliseconds); returns how many. */
    @Transactional
    public int purgeBefore(long cutoff) {
        jdbc.update("DELETE FROM " + CallRoomNotesTableInitializer.STILLS + " WHERE note_id IN (SELECT id FROM "
                + CallRoomNotesTableInitializer.NOTES + " WHERE created_at < ?)", cutoff);
        return jdbc.update("DELETE FROM " + CallRoomNotesTableInitializer.NOTES + " WHERE created_at < ?", cutoff);
    }
}
