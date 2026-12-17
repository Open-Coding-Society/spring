package com.open.spring.mvc.capstone.andon;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.open.spring.mvc.person.Person;

/** Reads and writes capstone_andon. Every change is a new row, so the history is the table itself. */
@Repository
public class AndonRepository {

    private static final String TABLE = AndonTableInitializer.TABLE;

    private static final RowMapper<AndonLight> ROW = (rs, rowNum) -> new AndonLight(
            rs.getLong("id"),
            rs.getLong("group_id"),
            AndonColor.valueOf(rs.getString("color")),
            rs.getString("reason"),
            rs.getString("set_by_uid"),
            rs.getString("set_by_name"),
            Instant.ofEpochMilli(rs.getLong("set_at")),
            rs.getString("acknowledged_by_uid"),
            rs.getString("acknowledged_by_name"),
            instantOrNull(rs, "acknowledged_at"));

    private final JdbcTemplate jdbc;

    public AndonRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Adds a light as this person set it now. */
    public void insert(long groupId, AndonColor color, String reason, Person setBy, Instant at) {
        jdbc.update("INSERT INTO " + TABLE + " (group_id, color, reason, set_by_uid, set_by_name, set_at) VALUES (?, ?, ?, ?, ?, ?)",
                groupId, color.name(), reason, setBy.getUid(), setBy.getName(), at.toEpochMilli());
    }

    /** Each team's newest light set at or after since; a team with none is absent. */
    public Map<Long, AndonLight> latestSince(Collection<Long> groupIds, Instant since) {
        Map<Long, AndonLight> latest = new HashMap<>();
        if (groupIds.isEmpty()) {
            return latest;
        }
        List<Object> args = new ArrayList<>(groupIds);
        args.add(since.toEpochMilli());
        jdbc.query("SELECT * FROM " + TABLE + " WHERE group_id IN (" + placeholders(groupIds.size()) + ") AND set_at >= ?"
                + " ORDER BY set_at DESC, id DESC", ROW, args.toArray())
                .forEach(light -> latest.putIfAbsent(light.groupId(), light));
        return latest;
    }

    /** These teams' lights set at or after from, newest first, at most limit of them. */
    public List<AndonLight> since(Collection<Long> groupIds, Instant from, int limit) {
        if (groupIds.isEmpty()) {
            return List.of();
        }
        List<Object> args = new ArrayList<>(groupIds);
        args.add(from.toEpochMilli());
        args.add(limit);
        return jdbc.query("SELECT * FROM " + TABLE + " WHERE group_id IN (" + placeholders(groupIds.size()) + ") AND set_at >= ?"
                + " ORDER BY set_at DESC, id DESC LIMIT ?", ROW, args.toArray());
    }

    /** The teacher's "On my way" on one light. */
    public void acknowledge(long id, Person by, Instant at) {
        jdbc.update("UPDATE " + TABLE + " SET acknowledged_by_uid = ?, acknowledged_by_name = ?, acknowledged_at = ? WHERE id = ?",
                by.getUid(), by.getName(), at.toEpochMilli(), id);
    }

    /** Drops the lights set before the cutoff. */
    public void deleteBefore(Instant cutoff) {
        jdbc.update("DELETE FROM " + TABLE + " WHERE set_at < ?", cutoff.toEpochMilli());
    }

    // One "?" per id: the ids go in as parameters, never as text.
    private static String placeholders(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
    }

    private static Instant instantOrNull(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : Instant.ofEpochMilli(value);
    }
}
