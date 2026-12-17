package com.open.spring.mvc.calls.helpline;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Reads and writes help_request_teams (HelpLineTableInitializer) with SQL that runs on SQLite and MySQL. */
@Repository
public class HelpLineStore {

    private static final String COLUMNS = "id, request_id, group_id, group_name, course, linked_by_uid, linked_at, "
            + "visit_by_uid, visit_by_name, visit_at";

    private final JdbcTemplate jdbc;

    public HelpLineStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Puts a request on a team's line; empty when it is already on one. */
    public Optional<HelpLineTicket> link(String requestId, long groupId, String team, String course, String linkedByUid,
            Instant at) {
        if (byRequest(requestId).isPresent()) {
            return Optional.empty();
        }
        jdbc.update("INSERT INTO " + HelpLineTableInitializer.TABLE
                + " (request_id, group_id, group_name, course, linked_by_uid, linked_at) VALUES (?, ?, ?, ?, ?, ?)",
                requestId, groupId, team, course, linkedByUid, at.toEpochMilli());
        return byRequest(requestId);
    }

    public Optional<HelpLineTicket> byRequest(String requestId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM " + HelpLineTableInitializer.TABLE + " WHERE request_id = ?",
                HelpLineStore::row, requestId).stream().findFirst();
    }

    /** The tickets of these requests, by request id. */
    public Map<String, HelpLineTicket> byRequests(Collection<String> requestIds) {
        if (requestIds.isEmpty()) {
            return Map.of();
        }
        String marks = requestIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        return jdbc.query("SELECT " + COLUMNS + " FROM " + HelpLineTableInitializer.TABLE + " WHERE request_id IN ("
                + marks + ")", HelpLineStore::row, requestIds.toArray()).stream()
                .collect(Collectors.toMap(HelpLineTicket::requestId, Function.identity()));
    }

    /** Records that a mentor answered this ticket; false when someone already had. */
    public boolean markVisited(String requestId, String mentorUid, String mentorName, Instant at) {
        return jdbc.update("UPDATE " + HelpLineTableInitializer.TABLE + " SET visit_by_uid = ?, visit_by_name = ?, "
                + "visit_at = ? WHERE request_id = ? AND visit_by_uid IS NULL",
                mentorUid, mentorName, at.toEpochMilli(), requestId) == 1;
    }

    public List<HelpLineTicket> visitedBy(String mentorUid, Instant since) {
        return jdbc.query("SELECT " + COLUMNS + " FROM " + HelpLineTableInitializer.TABLE
                + " WHERE visit_by_uid = ? AND visit_at >= ? ORDER BY visit_at DESC", HelpLineStore::row,
                mentorUid, since.toEpochMilli());
    }

    private static HelpLineTicket row(ResultSet rs, int index) throws SQLException {
        long visitAt = rs.getLong("visit_at");
        boolean visited = !rs.wasNull();
        return new HelpLineTicket(rs.getLong("id"), rs.getString("request_id"), rs.getLong("group_id"),
                rs.getString("group_name"), rs.getString("course"), rs.getString("linked_by_uid"),
                Instant.ofEpochMilli(rs.getLong("linked_at")), rs.getString("visit_by_uid"),
                rs.getString("visit_by_name"), visited ? Instant.ofEpochMilli(visitAt) : null);
    }
}
