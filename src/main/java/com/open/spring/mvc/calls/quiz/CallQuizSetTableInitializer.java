package com.open.spring.mvc.calls.quiz;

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
 * Creates call_quiz_set, the table behind {@link CallQuizSetEntity}, when calls are on: one statement that
 * SQLite and MySQL both read, safe to run on every boot (as CallRoomTableInitializer does for call_room).
 */
@Component
public class CallQuizSetTableInitializer {

    static final String TABLE = "call_quiz_set";

    private static final Logger logger = LoggerFactory.getLogger(CallQuizSetTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final CallsProperties properties;

    public CallQuizSetTableInitializer(JdbcTemplate jdbcTemplate, CallsProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    @Bean
    public ApplicationRunner createCallQuizSetTable() {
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
                    + "owner_uid VARCHAR(255) NOT NULL, "
                    + "course VARCHAR(16) NOT NULL, "
                    + "title VARCHAR(80) NOT NULL, "
                    + "questions TEXT NOT NULL, "
                    + "status VARCHAR(16) NOT NULL, "
                    + "approved_by_uid VARCHAR(255), "
                    + "created_at " + timestamp + " NOT NULL, "
                    + "updated_at " + timestamp + " NOT NULL)");
        } catch (DataAccessException e) {
            // The rest of Spring keeps running; the quiz routes fail until the table exists.
            logger.error("Could not create the {} table, so quiz sets can't be saved: {}", TABLE, e.getMessage());
        }
    }
}
