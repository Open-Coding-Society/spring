package com.open.spring.mvc.calls.guests;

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
 * Creates call_guest_code, the table behind {@link CallGuestCodeEntity}, when calls are on: one statement
 * that SQLite and MySQL both read, safe to run on every boot (as CallRoomTableInitializer does for call_room).
 */
@Component
public class CallGuestCodeTableInitializer {

    static final String TABLE = "call_guest_code";

    private static final Logger logger = LoggerFactory.getLogger(CallGuestCodeTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final CallsProperties properties;

    public CallGuestCodeTableInitializer(JdbcTemplate jdbcTemplate, CallsProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    @Bean
    public ApplicationRunner createCallGuestCodeTable() {
        return args -> {
            if (properties.isEnabled()) {
                initialize();
            }
        };
    }

    void initialize() {
        boolean mySql = CallTables.isMySql(jdbcTemplate);
        String timestamp = CallTables.timestampType(mySql);
        try {
            jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS " + TABLE + " ("
                    + CallTables.idColumn(mySql) + ", "
                    + "code_hash VARCHAR(64) NOT NULL UNIQUE, "
                    + "event_slug VARCHAR(80) NOT NULL, "
                    + "room_ids VARCHAR(255) NOT NULL, "
                    + "created_by_uid VARCHAR(255) NOT NULL, "
                    + "attested_at " + timestamp + " NOT NULL, "
                    + "expires_at " + timestamp + " NOT NULL, "
                    + "revoked_at " + timestamp + ", "
                    + "created_at " + timestamp + " NOT NULL)");
        } catch (DataAccessException e) {
            // The rest of Spring keeps running; the door code routes fail until the table exists.
            logger.error("Could not create the {} table, so door codes can't be made: {}", TABLE, e.getMessage());
        }
    }
}
