package com.open.spring.mvc.calls.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.open.spring.mvc.calls.CallsProperties;

/** Runs the event windows initializer against a real in-memory SQLite database, and reads its MySQL SQL. */
class CallEventWindowTableInitializerTest {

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

    private CallEventWindowTableInitializer initializer(JdbcTemplate template, boolean callsEnabled) {
        CallsProperties properties = new CallsProperties();
        properties.setEnabled(callsEnabled);
        return new CallEventWindowTableInitializer(template, properties);
    }

    private boolean tableExists() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'call_event_window'",
                Integer.class) == 1;
    }

    private void insert(long room, String key) {
        jdbc.update("INSERT INTO call_event_window (call_room_id, source_key, title, starts_at, ends_at, timezone, updated_at) "
                + "VALUES (?, ?, 'Demo Day', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'UTC', CURRENT_TIMESTAMP)", room, key);
    }

    @Test
    void createsTheTableWithEveryEntityColumnOnSqlite() {
        initializer(jdbc, true).initialize();

        assertEquals(List.of("id", "call_room_id", "source_key", "title", "starts_at", "ends_at", "timezone", "created_by_uid",
                "updated_at"), jdbc.queryForList("SELECT name FROM pragma_table_info('call_event_window')", String.class));
    }

    @Test
    void oneWindowPerEventPagePerRoomAndRunningAgainKeepsTheRows() {
        initializer(jdbc, true).initialize();
        insert(1, "/events/demo-day/");
        insert(2, "/events/demo-day/");
        assertThrows(DataAccessException.class, () -> insert(1, "/events/demo-day/"));

        initializer(jdbc, true).initialize();

        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM call_event_window", Integer.class));
    }

    @Test
    void onMySqlTheSameTableUsesMySqlTypes() {
        JdbcTemplate mySql = mock(JdbcTemplate.class);
        when(mySql.execute(any(ConnectionCallback.class))).thenReturn("MySQL");

        initializer(mySql, true).initialize();

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(mySql).execute(sql.capture());
        assertTrue(sql.getValue().contains("id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY"), sql.getValue());
        assertTrue(sql.getValue().contains("starts_at DATETIME(6) NOT NULL"), sql.getValue());
        assertTrue(sql.getValue().contains("UNIQUE (call_room_id, source_key)"), sql.getValue());
    }

    @Test
    void theBootRunnerCreatesTheTableOnlyWhenCallsAreOn() throws Exception {
        initializer(jdbc, false).createCallEventWindowTable().run(new DefaultApplicationArguments());
        assertFalse(tableExists());

        initializer(jdbc, true).createCallEventWindowTable().run(new DefaultApplicationArguments());
        assertTrue(tableExists());
    }
}
