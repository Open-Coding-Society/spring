package com.open.spring.mvc.calls.pairing;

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

/** Runs the paired screens' table initializer against a real in-memory SQLite database. */
class CallDisplayClaimTableInitializerTest {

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

    private CallDisplayClaimTableInitializer initializer(boolean callsEnabled) {
        CallsProperties properties = new CallsProperties();
        properties.setEnabled(callsEnabled);
        return new CallDisplayClaimTableInitializer(jdbc, properties);
    }

    private boolean tableExists() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'call_display_claim'",
                Integer.class) == 1;
    }

    @Test
    void runningTwiceKeepsTheRows() {
        initializer(true).initialize();
        jdbc.update("INSERT INTO call_display_claim (code_hash, secret_hash, code_expires_at, created_at) "
                + "VALUES ('c', 's', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");

        initializer(true).initialize();

        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM call_display_claim", Integer.class));
    }

    @Test
    void theBootRunnerCreatesTheTableOnlyWhenCallsAreOn() throws Exception {
        initializer(false).createCallDisplayClaimTable().run(new DefaultApplicationArguments());
        assertFalse(tableExists());

        initializer(true).createCallDisplayClaimTable().run(new DefaultApplicationArguments());
        assertTrue(tableExists());
    }
}
