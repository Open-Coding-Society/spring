package com.open.spring.mvc.capstone.andon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.open.spring.mvc.calls.CallsProperties;

/** Runs the andon table's initializer against a real in-memory SQLite database, twice, as every boot does. */
class AndonTableInitializerTest {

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

    private AndonTableInitializer initializer(boolean callsEnabled) {
        CallsProperties properties = new CallsProperties();
        properties.setEnabled(callsEnabled);
        return new AndonTableInitializer(jdbc, properties);
    }

    private boolean tableExists() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'capstone_andon'",
                Integer.class) == 1;
    }

    @Test
    void createsTheTableWithEveryColumnTheRepositoryReads() {
        initializer(true).initialize();

        assertEquals(List.of("id", "group_id", "color", "reason", "set_by_uid", "set_by_name", "set_at",
                "acknowledged_by_uid", "acknowledged_by_name", "acknowledged_at"),
                jdbc.queryForList("SELECT name FROM pragma_table_info('capstone_andon')", String.class));
    }

    @Test
    void runningTwiceKeepsTheLightsAlreadySet() {
        initializer(true).initialize();
        jdbc.update("INSERT INTO capstone_andon (group_id, color, set_by_uid, set_by_name, set_at) VALUES (12, 'RED', 'ada', 'ada', 1)");

        initializer(true).initialize();

        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM capstone_andon", Integer.class));
    }

    @Test
    void theBootRunnerCreatesTheTableOnlyWhenCallsAreOn() throws Exception {
        initializer(false).createCapstoneAndonTable().run(new DefaultApplicationArguments());
        assertFalse(tableExists());

        initializer(true).createCapstoneAndonTable().run(new DefaultApplicationArguments());
        assertTrue(tableExists());
    }
}
