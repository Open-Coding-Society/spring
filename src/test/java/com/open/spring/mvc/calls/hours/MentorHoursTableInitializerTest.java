package com.open.spring.mvc.calls.hours;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.open.spring.mvc.calls.CallsProperties;

/** Runs the mentor_hours initializer against a real in-memory SQLite database, twice. */
class MentorHoursTableInitializerTest {

    private SingleConnectionDataSource dataSource;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        dataSource = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        jdbc = new JdbcTemplate(dataSource);
    }

    @AfterEach
    void tearDown() {
        dataSource.destroy();
    }

    private MentorHoursTableInitializer initializer(boolean callsEnabled) {
        CallsProperties properties = new CallsProperties();
        properties.setEnabled(callsEnabled);
        return new MentorHoursTableInitializer(jdbc, properties);
    }

    private boolean tableExists() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'mentor_hours'",
                Integer.class) == 1;
    }

    @Test
    void runningTwiceKeepsTheRowsItHas() {
        initializer(true).initialize();
        new MentorHoursStore(jdbc).insertPending(MentorHoursStoreTest.hour("callmentor", 7L, 1_000L, 12));

        initializer(true).initialize();

        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mentor_hours", Integer.class));
    }

    @Test
    void theBootRunnerCreatesTheTableOnlyWhenCallsAreOn() throws Exception {
        initializer(false).createMentorHoursTable().run(new DefaultApplicationArguments());
        assertFalse(tableExists());

        initializer(true).createMentorHoursTable().run(new DefaultApplicationArguments());
        assertTrue(tableExists());
    }
}
