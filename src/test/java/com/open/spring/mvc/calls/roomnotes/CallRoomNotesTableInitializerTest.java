package com.open.spring.mvc.calls.roomnotes;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.open.spring.mvc.calls.CallsProperties;

/** The two notes tables are made on SQLite, with every column, and running again keeps their rows. */
class CallRoomNotesTableInitializerTest {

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

    private CallRoomNotesTableInitializer initializer() {
        CallsProperties properties = new CallsProperties();
        properties.setEnabled(true);
        return new CallRoomNotesTableInitializer(jdbc, properties);
    }

    @Test
    void createsBothTablesWithEveryColumn() {
        initializer().initialize();
        assertEquals(List.of("id", "call_room_id", "title", "saved_by", "created_at", "stills", "markdown"),
                jdbc.queryForList("SELECT name FROM pragma_table_info('call_room_notes')", String.class));
        assertEquals(List.of("id", "note_id", "position", "taken_at", "mime", "image"),
                jdbc.queryForList("SELECT name FROM pragma_table_info('call_room_note_stills')", String.class));
    }

    @Test
    void runningAgainKeepsExistingRows() {
        initializer().initialize();
        jdbc.update("INSERT INTO call_room_notes (call_room_id, title, saved_by, created_at, stills, markdown) VALUES (1, 'A', 'teacher', 0, 0, '')");
        initializer().initialize();
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM call_room_notes", Integer.class));
    }
}
