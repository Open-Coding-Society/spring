package com.open.spring.mvc.capstone.matching;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Reads and writes the match night tables (MatchingTableInitializer); a ranking is stored as a JSON array. */
@Repository
public class MatchingStore {

    /** Who a sheet ranks for: a mentor ranks teams, a team ranks mentors. */
    public enum Side {
        MENTOR, TEAM
    }

    /** One ranking: a mentor's (owner is their uid) or a team's (owner is its project permalink). */
    public record Sheet(Side side, String owner, List<String> ranking, Instant updatedAt) {}

    /** One pair staff confirmed, and what the approval said. */
    public record Confirmed(String project, String mentorUid, String status, Instant confirmedAt) {}

    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcTemplate jdbc;

    public MatchingStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void saveSheet(String event, Side side, String owner, List<String> ranking, String byUid, Instant at) {
        String json = write(ranking);
        int updated = jdbc.update("UPDATE " + MatchingTableInitializer.SHEETS + " SET ranking = ?, updated_by_uid = ?, "
                + "updated_at = ? WHERE event_slug = ? AND side = ? AND owner_key = ?",
                json, byUid, at.toEpochMilli(), event, side.name(), owner);
        if (updated == 0) {
            jdbc.update("INSERT INTO " + MatchingTableInitializer.SHEETS + " (event_slug, side, owner_key, ranking, "
                    + "updated_by_uid, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
                    event, side.name(), owner, json, byUid, at.toEpochMilli());
        }
    }

    public Optional<Sheet> sheet(String event, Side side, String owner) {
        return jdbc.query("SELECT * FROM " + MatchingTableInitializer.SHEETS + " WHERE event_slug = ? AND side = ? "
                + "AND owner_key = ?", (rs, i) -> sheet(rs), event, side.name(), owner).stream().findFirst();
    }

    public List<Sheet> sheets(String event) {
        return jdbc.query("SELECT * FROM " + MatchingTableInitializer.SHEETS + " WHERE event_slug = ? ORDER BY id",
                (rs, i) -> sheet(rs), event);
    }

    public void confirm(String event, String project, String mentorUid, String byUid, String status, Instant at) {
        int updated = jdbc.update("UPDATE " + MatchingTableInitializer.CONFIRMED + " SET confirmed_by_uid = ?, status = ?, "
                + "confirmed_at = ? WHERE event_slug = ? AND project = ? AND mentor_uid = ?",
                byUid, status, at.toEpochMilli(), event, project, mentorUid);
        if (updated == 0) {
            jdbc.update("INSERT INTO " + MatchingTableInitializer.CONFIRMED + " (event_slug, project, mentor_uid, "
                    + "confirmed_by_uid, status, confirmed_at) VALUES (?, ?, ?, ?, ?, ?)",
                    event, project, mentorUid, byUid, status, at.toEpochMilli());
        }
    }

    public List<Confirmed> confirmed(String event) {
        return jdbc.query("SELECT * FROM " + MatchingTableInitializer.CONFIRMED + " WHERE event_slug = ? ORDER BY id",
                (rs, i) -> new Confirmed(rs.getString("project"), rs.getString("mentor_uid"), rs.getString("status"),
                        Instant.ofEpochMilli(rs.getLong("confirmed_at"))), event);
    }

    private static Sheet sheet(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Sheet(Side.valueOf(rs.getString("side")), rs.getString("owner_key"), read(rs.getString("ranking")),
                Instant.ofEpochMilli(rs.getLong("updated_at")));
    }

    private static String write(List<String> ranking) {
        try {
            return JSON.writeValueAsString(ranking);
        } catch (IOException e) {
            throw new IllegalStateException("a ranking could not be written", e);
        }
    }

    private static List<String> read(String json) {
        try {
            return JSON.readValue(json, new TypeReference<List<String>>() {});
        } catch (IOException e) {
            return List.of();
        }
    }
}
