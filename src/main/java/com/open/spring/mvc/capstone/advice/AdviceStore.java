package com.open.spring.mvc.capstone.advice;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Reads and writes the advice tables (AdviceTableInitializer) with SQL that runs on SQLite and MySQL. */
@Repository
public class AdviceStore {

    /** A mentor's advice to a team. */
    public record Advice(long id, long groupId, String mentorUid, String mentorName, String text, Instant createdAt) {}

    /** A commit that answers an advice; addedByUid is null when a refresh linked it. */
    public record Receipt(long id, long adviceId, String sha, String url, String message, String author,
            Instant committedAt, String addedByUid, Instant createdAt) {}

    private static final int MOST_ADVICE = 200;

    private final JdbcTemplate jdbc;

    public AdviceStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long addAdvice(long groupId, String mentorUid, String mentorName, String text, Instant at) {
        jdbc.update("INSERT INTO " + AdviceTableInitializer.ADVICE
                + " (group_id, mentor_uid, mentor_name, text, created_at) VALUES (?, ?, ?, ?, ?)",
                groupId, mentorUid, mentorName, text, at.toEpochMilli());
        Long id = jdbc.queryForObject("SELECT MAX(id) FROM " + AdviceTableInitializer.ADVICE
                + " WHERE group_id = ? AND mentor_uid = ? AND created_at = ?", Long.class, groupId, mentorUid, at.toEpochMilli());
        return id == null ? 0 : id;
    }

    public Optional<Advice> advice(long id) {
        return jdbc.query("SELECT * FROM " + AdviceTableInitializer.ADVICE + " WHERE id = ?", (rs, i) -> advice(rs), id)
                .stream().findFirst();
    }

    /** A team's advice, newest first. */
    public List<Advice> adviceFor(long groupId) {
        return jdbc.query("SELECT * FROM " + AdviceTableInitializer.ADVICE + " WHERE group_id = ? ORDER BY created_at DESC, "
                + "id DESC LIMIT " + MOST_ADVICE, (rs, i) -> advice(rs), groupId);
    }

    /** Links a commit to an advice; false when it already is. */
    public boolean addReceipt(long adviceId, String sha, String url, String message, String author, Instant committedAt,
            String addedByUid, Instant at) {
        Integer existing = jdbc.queryForObject("SELECT COUNT(*) FROM " + AdviceTableInitializer.RECEIPTS
                + " WHERE advice_id = ? AND sha = ?", Integer.class, adviceId, sha);
        if (existing != null && existing > 0) {
            return false;
        }
        jdbc.update("INSERT INTO " + AdviceTableInitializer.RECEIPTS + " (advice_id, sha, url, message, author, "
                + "committed_at, added_by_uid, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                adviceId, sha, url, message, author, committedAt == null ? null : committedAt.toEpochMilli(), addedByUid,
                at.toEpochMilli());
        return true;
    }

    /** The receipts of these advice, oldest first. */
    public List<Receipt> receiptsFor(Collection<Long> adviceIds) {
        if (adviceIds.isEmpty()) {
            return List.of();
        }
        String marks = adviceIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        return jdbc.query("SELECT * FROM " + AdviceTableInitializer.RECEIPTS + " WHERE advice_id IN (" + marks
                + ") ORDER BY created_at, id", (rs, i) -> {
                    long committed = rs.getLong("committed_at");
                    Instant committedAt = rs.wasNull() ? null : Instant.ofEpochMilli(committed);
                    return new Receipt(rs.getLong("id"), rs.getLong("advice_id"), rs.getString("sha"), rs.getString("url"),
                            rs.getString("message"), rs.getString("author"), committedAt, rs.getString("added_by_uid"),
                            Instant.ofEpochMilli(rs.getLong("created_at")));
                }, adviceIds.toArray());
    }

    public Optional<String> repoOf(long groupId) {
        return jdbc.queryForList("SELECT repo FROM " + AdviceTableInitializer.REPOS + " WHERE group_id = ?", String.class,
                groupId).stream().findFirst();
    }

    public void setRepo(long groupId, String repo, String setByUid, Instant at) {
        int updated = jdbc.update("UPDATE " + AdviceTableInitializer.REPOS + " SET repo = ?, set_by_uid = ?, updated_at = ? "
                + "WHERE group_id = ?", repo, setByUid, at.toEpochMilli(), groupId);
        if (updated == 0) {
            jdbc.update("INSERT INTO " + AdviceTableInitializer.REPOS + " (group_id, repo, set_by_uid, updated_at) "
                    + "VALUES (?, ?, ?, ?)", groupId, repo, setByUid, at.toEpochMilli());
        }
    }

    public boolean optedIn(String uid) {
        return jdbc.queryForList("SELECT opted_in FROM " + AdviceTableInitializer.OPT_INS + " WHERE uid = ?", Integer.class,
                uid).stream().findFirst().orElse(0) == 1;
    }

    public void setOptIn(String uid, boolean optIn, Instant at) {
        int value = optIn ? 1 : 0;
        int updated = jdbc.update("UPDATE " + AdviceTableInitializer.OPT_INS + " SET opted_in = ?, updated_at = ? WHERE uid = ?",
                value, at.toEpochMilli(), uid);
        if (updated == 0) {
            jdbc.update("INSERT INTO " + AdviceTableInitializer.OPT_INS + " (uid, opted_in, updated_at) VALUES (?, ?, ?)",
                    uid, value, at.toEpochMilli());
        }
    }

    private static Advice advice(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Advice(rs.getLong("id"), rs.getLong("group_id"), rs.getString("mentor_uid"), rs.getString("mentor_name"),
                rs.getString("text"), Instant.ofEpochMilli(rs.getLong("created_at")));
    }
}
