package com.open.spring.mvc.calls.hours;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.open.spring.mvc.calls.CallsProperties;

/** The mentor_hours rows on real SQLite: one row per mentor per call, and a decision only once. */
class MentorHoursStoreTest {

    private SingleConnectionDataSource dataSource;
    private MentorHoursStore store;

    /** A pending hour of this mentor in this room, starting at this epoch milli. */
    static MentorHour hour(String uid, long roomId, long startedAt, int minutes) {
        return MentorHour.pending(uid, uid + " name", roomId, "GROUP", "12", "OCS Comm and Cap",
                Instant.ofEpochMilli(startedAt), Instant.ofEpochMilli(startedAt + minutes * 60_000L), minutes,
                Instant.ofEpochMilli(startedAt + minutes * 60_000L));
    }

    @BeforeEach
    void setUp() {
        dataSource = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        CallsProperties properties = new CallsProperties();
        properties.setEnabled(true);
        new MentorHoursTableInitializer(jdbc, properties).initialize();
        store = new MentorHoursStore(jdbc);
    }

    @AfterEach
    void tearDown() {
        dataSource.destroy();
    }

    @Test
    void theSameCallIsWrittenOncePerMentor() {
        assertTrue(store.insertPending(hour("callmentor", 7L, 1_000L, 12)));
        assertFalse(store.insertPending(hour("callmentor", 7L, 1_000L, 12)));
        assertTrue(store.insertPending(hour("callmentor2", 7L, 1_000L, 12)));

        assertEquals(2, store.find(null, null).size());
    }

    @Test
    void aDecisionIsMadeOnceAndKeepsWhoMadeIt() {
        store.insertPending(hour("callmentor", 7L, 1_000L, 12));
        long id = store.find("callmentor", null).get(0).id();

        assertTrue(store.decide(id, MentorHour.Status.APPROVED, 10, "Great board", "callteacher", "Avery Teacher",
                Instant.ofEpochMilli(5_000_000L)));
        assertFalse(store.decide(id, MentorHour.Status.REJECTED, null, "late", "calladmin", "Quinn Admin",
                Instant.ofEpochMilli(6_000_000L)), "a second decision changes nothing");

        MentorHour row = store.byId(id).orElseThrow();
        assertEquals(MentorHour.Status.APPROVED, row.status());
        assertEquals(10, row.approvedMinutes());
        assertEquals("Great board", row.note());
        assertEquals("Avery Teacher", row.decidedByName());
    }

    @Test
    void rowsComeNewestFirstAndFilterByStatus() {
        store.insertPending(hour("callmentor", 7L, 1_000L, 12));
        store.insertPending(hour("callmentor", 8L, 9_000_000L, 20));
        long older = store.find("callmentor", null).get(1).id();
        store.decide(older, MentorHour.Status.REJECTED, null, "Not a mentor hour", "callteacher", "Avery Teacher",
                Instant.ofEpochMilli(9_500_000L));

        List<MentorHour> all = store.find("callmentor", null);
        assertEquals(List.of(8L, 7L), all.stream().map(MentorHour::callRoomId).toList());
        assertEquals(List.of(8L), store.find(null, MentorHour.Status.PENDING).stream().map(MentorHour::callRoomId).toList());
        assertEquals(List.of(7L), store.find(null, MentorHour.Status.REJECTED).stream().map(MentorHour::callRoomId).toList());
    }
}
