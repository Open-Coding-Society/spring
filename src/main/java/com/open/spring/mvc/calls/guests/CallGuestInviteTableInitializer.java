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
 * Creates call_guest_invite, the table behind {@link CallGuestInviteEntity}, when calls are on: one statement
 * that SQLite and MySQL both read, safe to run on every boot (as CallRoomTableInitializer does for call_room).
 */
@Component
public class CallGuestInviteTableInitializer {

    static final String TABLE = "call_guest_invite";

    private static final Logger logger = LoggerFactory.getLogger(CallGuestInviteTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final CallsProperties properties;

    public CallGuestInviteTableInitializer(JdbcTemplate jdbcTemplate, CallsProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    @Bean
    public ApplicationRunner createCallGuestInviteTable() {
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
                    + "room_id BIGINT NOT NULL, "
                    + "token_hash VARCHAR(64) NOT NULL UNIQUE, "
                    + "guest_name VARCHAR(60) NOT NULL, "
                    + "organization VARCHAR(80), "
                    + "starts_at " + timestamp + " NOT NULL, "
                    + "ends_at " + timestamp + " NOT NULL, "
                    + "created_by_uid VARCHAR(255) NOT NULL, "
                    + "used_at " + timestamp + ", "
                    + "revoked_at " + timestamp + ", "
                    + "created_at " + timestamp + " NOT NULL)");
        } catch (DataAccessException e) {
            // The rest of Spring keeps running; the invite routes fail until the table exists.
            logger.error("Could not create the {} table, so guest speakers can't be invited: {}", TABLE, e.getMessage());
        }
    }
}
