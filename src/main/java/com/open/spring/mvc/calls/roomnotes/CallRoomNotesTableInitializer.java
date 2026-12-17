package com.open.spring.mvc.calls.roomnotes;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallTables;
import com.open.spring.mvc.calls.CallsProperties;

/**
 * Creates call_room_notes and call_room_note_stills when calls are on, on SQLite or MySQL. Times are
 * epoch milliseconds, so the purge reads the same whatever zone the server runs in.
 */
@Component
public class CallRoomNotesTableInitializer {

    static final String NOTES = "call_room_notes";
    static final String STILLS = "call_room_note_stills";

    private static final Logger logger = LoggerFactory.getLogger(CallRoomNotesTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final CallsProperties properties;

    public CallRoomNotesTableInitializer(JdbcTemplate jdbcTemplate, CallsProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    @Bean
    public ApplicationRunner createCallRoomNotesTables() {
        return args -> {
            if (properties.isEnabled()) {
                initialize();
            }
        };
    }

    void initialize() {
        boolean mySql = CallTables.isMySql(jdbcTemplate);
        try {
            jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS " + NOTES + " ("
                    + CallTables.idColumn(mySql) + ", "
                    + "call_room_id BIGINT NOT NULL, "
                    + "title VARCHAR(120) NOT NULL, "
                    + "saved_by VARCHAR(255) NOT NULL, "
                    + "created_at BIGINT NOT NULL, "
                    + "stills INTEGER NOT NULL, "
                    + "markdown " + (mySql ? "MEDIUMTEXT" : "TEXT") + " NOT NULL)");
            jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS " + STILLS + " ("
                    + CallTables.idColumn(mySql) + ", "
                    + "note_id BIGINT NOT NULL, "
                    + "position INTEGER NOT NULL, "
                    + "taken_at BIGINT NOT NULL, "
                    + "mime VARCHAR(32) NOT NULL, "
                    + "image " + (mySql ? "MEDIUMBLOB" : "BLOB") + " NOT NULL)");
        } catch (DataAccessException e) {
            logger.error("Could not create the room notes tables, so notes can't be saved: {}", e.getMessage());
        }
    }
}
