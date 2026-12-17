package com.open.spring.mvc.calls.hours;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Reads and writes mentor_hours (MentorHoursTableInitializer) with plain SQL that runs on SQLite and MySQL. */
@Repository
public class MentorHoursStore {

    private static final String COLUMNS = "id, mentor_uid, mentor_name, call_room_id, context_type, context_key, "
            + "room_title, started_at, ended_at, supervised_minutes, approved_minutes, status, note, decided_by_uid, "
            + "decided_by_name, decided_at, created_at";
    /** The most rows one list returns; a mentor or a school has far fewer pending at once. */
    static final int LIMIT = 500;

    private final JdbcTemplate jdbc;

    public MentorHoursStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Writes a pending hour; false when this mentor already has one for this call. */
    public boolean insertPending(MentorHour hour) {
        Integer existing = jdbc.queryForObject("SELECT COUNT(*) FROM " + MentorHoursTableInitializer.TABLE
                + " WHERE call_room_id = ? AND mentor_uid = ? AND started_at = ?", Integer.class,
                hour.callRoomId(), hour.mentorUid(), hour.startedAt().toEpochMilli());
        if (existing != null && existing > 0) {
            return false;
        }
        jdbc.update("INSERT INTO " + MentorHoursTableInitializer.TABLE + " (mentor_uid, mentor_name, call_room_id, "
                + "context_type, context_key, room_title, started_at, ended_at, supervised_minutes, status, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                hour.mentorUid(), hour.mentorName(), hour.callRoomId(), hour.contextType(), hour.contextKey(),
                hour.roomTitle(), hour.startedAt().toEpochMilli(), hour.endedAt().toEpochMilli(),
                hour.supervisedMinutes(), MentorHour.Status.PENDING.name(), hour.createdAt().toEpochMilli());
        return true;
    }

    /** Hours newest call first, for one mentor and in one status when given. */
    public List<MentorHour> find(String mentorUid, MentorHour.Status status) {
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM " + MentorHoursTableInitializer.TABLE + " WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (mentorUid != null) {
            sql.append(" AND mentor_uid = ?");
            args.add(mentorUid);
        }
        if (status != null) {
            sql.append(" AND status = ?");
            args.add(status.name());
        }
        sql.append(" ORDER BY started_at DESC, id DESC LIMIT ").append(LIMIT);
        return jdbc.query(sql.toString(), MentorHoursStore::row, args.toArray());
    }

    public Optional<MentorHour> byId(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM " + MentorHoursTableInitializer.TABLE + " WHERE id = ?",
                MentorHoursStore::row, id).stream().findFirst();
    }

    /** Decides a pending hour; false when it was already decided (the first decision stands). */
    public boolean decide(long id, MentorHour.Status status, Integer approvedMinutes, String note, String deciderUid,
            String deciderName, Instant at) {
        return jdbc.update("UPDATE " + MentorHoursTableInitializer.TABLE + " SET status = ?, approved_minutes = ?, "
                + "note = ?, decided_by_uid = ?, decided_by_name = ?, decided_at = ? WHERE id = ? AND status = ?",
                status.name(), approvedMinutes, note, deciderUid, deciderName, at.toEpochMilli(), id,
                MentorHour.Status.PENDING.name()) == 1;
    }

    private static MentorHour row(ResultSet rs, int index) throws SQLException {
        long decidedAt = rs.getLong("decided_at");
        boolean decided = !rs.wasNull();
        int approved = rs.getInt("approved_minutes");
        boolean hasApproved = !rs.wasNull();
        return new MentorHour(rs.getLong("id"), rs.getString("mentor_uid"), rs.getString("mentor_name"),
                rs.getLong("call_room_id"), rs.getString("context_type"), rs.getString("context_key"),
                rs.getString("room_title"), Instant.ofEpochMilli(rs.getLong("started_at")),
                Instant.ofEpochMilli(rs.getLong("ended_at")), rs.getInt("supervised_minutes"),
                hasApproved ? approved : null, MentorHour.Status.valueOf(rs.getString("status")), rs.getString("note"),
                rs.getString("decided_by_uid"), rs.getString("decided_by_name"),
                decided ? Instant.ofEpochMilli(decidedAt) : null, Instant.ofEpochMilli(rs.getLong("created_at")));
    }
}
