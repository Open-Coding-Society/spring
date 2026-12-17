package com.open.spring.mvc.calls.events;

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
 * Creates call_event_window, the table behind {@link CallEventWindowEntity}, when calls are on, the same way
 * CallAttendanceTableInitializer creates call_attendance. One window per event page per room.
 */
@Component
public class CallEventWindowTableInitializer {

    static final String TABLE = "call_event_window";

    private static final Logger logger = LoggerFactory.getLogger(CallEventWindowTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final CallsProperties properties;

    public CallEventWindowTableInitializer(JdbcTemplate jdbcTemplate, CallsProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    @Bean
    public ApplicationRunner createCallEventWindowTable() {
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
                    + "call_room_id BIGINT NOT NULL, "
                    + "source_key VARCHAR(200) NOT NULL, "
                    + "title VARCHAR(200) NOT NULL, "
                    + "starts_at " + timestamp + " NOT NULL, "
                    + "ends_at " + timestamp + " NOT NULL, "
                    + "timezone VARCHAR(64) NOT NULL, "
                    + "created_by_uid VARCHAR(255), "
                    + "updated_at " + timestamp + " NOT NULL, "
                    + "UNIQUE (call_room_id, source_key))");
        } catch (DataAccessException e) {
            // The rest of calls keeps running; only the windows routes and the window rule need the table.
            logger.error("Could not create the {} table, so event windows won't save: {}", TABLE, e.getMessage());
        }
    }
}
