package com.open.spring.mvc.calls.helpline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.open.spring.mvc.calls.CallsProperties;

/** Runs the help_request_teams initializer against a real in-memory SQLite database, twice. */
class HelpLineTableInitializerTest {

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

    private HelpLineTableInitializer initializer(boolean callsEnabled) {
        CallsProperties properties = new CallsProperties();
        properties.setEnabled(callsEnabled);
        return new HelpLineTableInitializer(jdbc, properties);
    }

    @Test
    void runningTwiceKeepsTheLinksItHas() {
        initializer(true).initialize();
        HelpLineStore store = new HelpLineStore(jdbc);
        store.link("req-1", 12L, "OCS Comm and Cap", "csa", "callstudent1", Instant.EPOCH);

        initializer(true).initialize();

        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM help_request_teams", Integer.class));
        assertTrue(store.link("req-1", 13L, "Jarvis3000", "csa", "callstudent1", Instant.EPOCH).isEmpty(),
                "a request is on one team's line at most");
    }

    @Test
    void theBootRunnerCreatesTheTableOnlyWhenCallsAreOn() throws Exception {
        initializer(false).createHelpLineTable().run(new DefaultApplicationArguments());
        assertFalse(jdbc.queryForObject("SELECT COUNT(*) FROM sqlite_master WHERE name = 'help_request_teams'", Integer.class) == 1);

        initializer(true).createHelpLineTable().run(new DefaultApplicationArguments());
        assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM sqlite_master WHERE name = 'help_request_teams'", Integer.class) == 1);
    }
}
