package com.open.spring.mvc.capstone.advice;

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

/** Runs the advice tables' initializer against a real in-memory SQLite database, twice. */
class AdviceTableInitializerTest {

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

    private AdviceTableInitializer initializer(boolean callsEnabled) {
        CallsProperties properties = new CallsProperties();
        properties.setEnabled(callsEnabled);
        return new AdviceTableInitializer(jdbc, properties);
    }

    private List<String> tables() {
        return jdbc.queryForList("SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'capstone_advice%' "
                + "ORDER BY name", String.class);
    }

    @Test
    void runningTwiceKeepsWhatTheTablesHold() {
        initializer(true).initialize();
        AdviceStore store = new AdviceStore(jdbc);
        long id = store.addAdvice(12L, "callmentor", "Morgan Mentor", "Split the login form", Instant.EPOCH);
        store.addReceipt(id, "12a552bd", "https://github.com/a/b/commit/12a552bd", "msg", null, Instant.EPOCH, "callstudent1",
                Instant.EPOCH);

        initializer(true).initialize();

        assertEquals(1, store.adviceFor(12L).size());
        assertEquals(1, store.receiptsFor(List.of(id)).size());
    }

    @Test
    void theBootRunnerCreatesTheTablesOnlyWhenCallsAreOn() throws Exception {
        initializer(false).createAdviceTables().run(new DefaultApplicationArguments());
        assertTrue(tables().isEmpty());

        initializer(true).createAdviceTables().run(new DefaultApplicationArguments());
        assertEquals(List.of("capstone_advice", "capstone_advice_opt_in", "capstone_advice_receipt", "capstone_advice_repo"),
                tables());
    }
}
