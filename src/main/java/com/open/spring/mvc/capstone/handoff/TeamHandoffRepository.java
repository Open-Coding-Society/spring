package com.open.spring.mvc.capstone.handoff;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.open.spring.mvc.person.Person;

/** Reads and writes capstone_handoff: one row per team, links one per line. */
@Repository
public class TeamHandoffRepository {

    private static final String TABLE = TeamHandoffTableInitializer.TABLE;

    private static final RowMapper<TeamHandoff> ROW = (rs, rowNum) -> new TeamHandoff(
            rs.getLong("group_id"),
            text(rs, "works"),
            text(rs, "next_steps"),
            text(rs, "gotchas"),
            linksOf(rs.getString("links")),
            rs.getString("updated_by_uid"),
            rs.getString("updated_by_name"),
            Instant.ofEpochMilli(rs.getLong("updated_at")),
            longOrNull(rs, "inherited_by_group_id"),
            rs.getString("linked_by_uid"),
            instantOrNull(rs, "linked_at"));

    private final JdbcTemplate jdbc;

    public TeamHandoffRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<TeamHandoff> find(long groupId) {
        return jdbc.query("SELECT * FROM " + TABLE + " WHERE group_id = ?", ROW, groupId).stream().findFirst();
    }

    /** The handoffs a teacher linked to this team, newest first. */
    public List<TeamHandoff> inheritedBy(long groupId) {
        return jdbc.query("SELECT * FROM " + TABLE + " WHERE inherited_by_group_id = ? ORDER BY updated_at DESC", ROW, groupId);
    }

    /** Writes the team's notes, keeping the link a teacher made. */
    public void save(long groupId, String works, String next, String gotchas, List<String> links, Person by, Instant at) {
        Object[] update = { works, next, gotchas, String.join("\n", links), by.getUid(), by.getName(), at.toEpochMilli(), groupId };
        String set = "UPDATE " + TABLE + " SET works = ?, next_steps = ?, gotchas = ?, links = ?, updated_by_uid = ?, "
                + "updated_by_name = ?, updated_at = ? WHERE group_id = ?";
        if (jdbc.update(set, update) > 0) {
            return;
        }
        try {
            jdbc.update("INSERT INTO " + TABLE + " (group_id, works, next_steps, gotchas, links, updated_by_uid, updated_by_name, "
                    + "updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    groupId, works, next, gotchas, String.join("\n", links), by.getUid(), by.getName(), at.toEpochMilli());
        } catch (DuplicateKeyException e) {
            jdbc.update(set, update); // a teammate's first save landed in between
        }
    }

    /** Links the team's notes to the team that takes the project on, or unlinks them (toGroupId null). */
    public void link(long groupId, Long toGroupId, Person by, Instant at) {
        jdbc.update("UPDATE " + TABLE + " SET inherited_by_group_id = ?, linked_by_uid = ?, linked_at = ? WHERE group_id = ?",
                toGroupId, by.getUid(), at.toEpochMilli(), groupId);
    }

    private static String text(ResultSet rs, String column) throws SQLException {
        String value = rs.getString(column);
        return value == null ? "" : value;
    }

    private static List<String> linksOf(String stored) {
        return stored == null || stored.isBlank() ? List.of() : Arrays.stream(stored.split("\n")).filter(link -> !link.isBlank()).toList();
    }

    private static Long longOrNull(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Instant instantOrNull(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : Instant.ofEpochMilli(value);
    }
}
