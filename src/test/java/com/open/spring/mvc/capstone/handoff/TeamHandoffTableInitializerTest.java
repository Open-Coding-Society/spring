package com.open.spring.mvc.capstone.handoff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.open.spring.mvc.calls.CallsProperties;

/** Runs the handoff table's initializer against a real in-memory SQLite database, twice, as every boot does. */
class TeamHandoffTableInitializerTest {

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

    private TeamHandoffTableInitializer initializer(boolean callsEnabled) {
        CallsProperties properties = new CallsProperties();
        properties.setEnabled(callsEnabled);
        return new TeamHandoffTableInitializer(jdbc, properties);
    }

    private boolean tableExists() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'capstone_handoff'",
                Integer.class) == 1;
    }

    @Test
    void createsTheTableWithEveryColumnTheRepositoryReads() {
        initializer(true).initialize();

        assertEquals(List.of("id", "group_id", "works", "next_steps", "gotchas", "links", "updated_by_uid",
                "updated_by_name", "updated_at", "inherited_by_group_id", "linked_by_uid", "linked_at"),
                jdbc.queryForList("SELECT name FROM pragma_table_info('capstone_handoff')", String.class));
    }

    @Test
    void runningTwiceKeepsTheHandoffsAndEachTeamHasOne() {
        initializer(true).initialize();
        jdbc.update("INSERT INTO capstone_handoff (group_id, works, updated_by_uid, updated_at) VALUES (12, 'the demo', 'ada', 1)");

        initializer(true).initialize();

        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM capstone_handoff", Integer.class));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO capstone_handoff (group_id, works, updated_by_uid, updated_at) VALUES (12, 'again', 'ada', 2)"));
    }

    @Test
    void theBootRunnerCreatesTheTableOnlyWhenCallsAreOn() throws Exception {
        initializer(false).createCapstoneHandoffTable().run(new DefaultApplicationArguments());
        assertFalse(tableExists());

        initializer(true).createCapstoneHandoffTable().run(new DefaultApplicationArguments());
        assertTrue(tableExists());
    }
}
