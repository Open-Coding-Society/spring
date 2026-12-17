package com.open.spring.mvc.capstone.matching;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.open.spring.mvc.calls.CallsProperties;

/** Runs the match night tables' initializer against a real in-memory SQLite database, twice. */
class MatchingTableInitializerTest {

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

    private MatchingTableInitializer initializer(boolean callsEnabled) {
        CallsProperties properties = new CallsProperties();
        properties.setEnabled(callsEnabled);
        return new MatchingTableInitializer(jdbc, properties);
    }

    @Test
    void runningTwiceKeepsTheSheetsAndConfirmations() {
        initializer(true).initialize();
        MatchingStore store = new MatchingStore(jdbc);
        store.saveSheet("demo-day", MatchingStore.Side.MENTOR, "callmentor", List.of("/capstone/a/"), "callmentor", Instant.EPOCH);
        store.confirm("demo-day", "/capstone/a/", "callmentor", "callteacher", "approved", Instant.EPOCH);

        initializer(true).initialize();

        assertEquals(List.of("/capstone/a/"), store.sheet("demo-day", MatchingStore.Side.MENTOR, "callmentor").orElseThrow().ranking());
        assertEquals(1, store.confirmed("demo-day").size());
    }

    @Test
    void theBootRunnerCreatesTheTablesOnlyWhenCallsAreOn() throws Exception {
        initializer(false).createMatchingTables().run(new DefaultApplicationArguments());
        assertTrue(jdbc.queryForList("SELECT name FROM sqlite_master WHERE name LIKE 'capstone_match%'", String.class).isEmpty());

        initializer(true).createMatchingTables().run(new DefaultApplicationArguments());
        assertEquals(List.of("capstone_match_confirmed", "capstone_match_sheet"), jdbc.queryForList(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'capstone_match%' ORDER BY name", String.class));
    }
}
