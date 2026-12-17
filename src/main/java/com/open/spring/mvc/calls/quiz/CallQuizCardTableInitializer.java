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
 * Creates call_quiz_card, the table behind {@link CallQuizCardEntity}, when calls are on: one statement that
 * SQLite and MySQL both read, safe to run on every boot (as CallRoomTableInitializer does for call_room).
 */
@Component
public class CallQuizCardTableInitializer {

    static final String TABLE = "call_quiz_card";

    private static final Logger logger = LoggerFactory.getLogger(CallQuizCardTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final CallsProperties properties;

    public CallQuizCardTableInitializer(JdbcTemplate jdbcTemplate, CallsProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    @Bean
    public ApplicationRunner createCallQuizCardTable() {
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
                    + "course VARCHAR(16) NOT NULL, "
                    + "card_number INT NOT NULL, "
                    + "student_uid VARCHAR(255) NOT NULL, "
                    + "created_at " + timestamp + " NOT NULL, "
                    + "UNIQUE (course, card_number))");
        } catch (DataAccessException e) {
            // The rest of Spring keeps running; the quiz routes fail until the table exists.
            logger.error("Could not create the {} table, so answer cards can't be given out: {}", TABLE, e.getMessage());
        }
    }
}
