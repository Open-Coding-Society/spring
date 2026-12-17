package com.open.spring.mvc.calls.hours;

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
 * Creates mentor_hours when calls are on, for databases managed with ddl-auto=none. Only a missing table
 * is created; times are epoch milliseconds so the same statement runs on SQLite and MySQL. One row per
 * mentor per call: the unique key makes a second CallEnded for the same call write nothing.
 */
@Component
public class MentorHoursTableInitializer {

    static final String TABLE = "mentor_hours";

    private static final Logger logger = LoggerFactory.getLogger(MentorHoursTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final CallsProperties properties;

    public MentorHoursTableInitializer(JdbcTemplate jdbcTemplate, CallsProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    @Bean
    public ApplicationRunner createMentorHoursTable() {
        return args -> {
            if (properties.isEnabled()) {
                initialize();
            }
        };
    }

    void initialize() {
        boolean mySql = CallTables.isMySql(jdbcTemplate);
        try {
            jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS " + TABLE + " ("
                    + CallTables.idColumn(mySql) + ", "
                    + "mentor_uid VARCHAR(255) NOT NULL, "
                    + "mentor_name VARCHAR(255) NOT NULL, "
                    + "call_room_id BIGINT NOT NULL, "
                    + "context_type VARCHAR(16) NOT NULL, "
                    + "context_key VARCHAR(64) NOT NULL, "
                    + "room_title VARCHAR(255), "
                    + "started_at BIGINT NOT NULL, "
                    + "ended_at BIGINT NOT NULL, "
                    + "supervised_minutes INTEGER NOT NULL, "
                    + "approved_minutes INTEGER, "
                    + "status VARCHAR(16) NOT NULL, "
                    + "note VARCHAR(500), "
                    + "decided_by_uid VARCHAR(255), "
                    + "decided_by_name VARCHAR(255), "
                    + "decided_at BIGINT, "
                    + "created_at BIGINT NOT NULL, "
                    + "UNIQUE (call_room_id, mentor_uid, started_at))");
        } catch (DataAccessException e) {
            // The rest of Spring keeps running; /api/mentor-hours answers 503 CALLS_UNAVAILABLE until it exists.
            logger.error("Could not create the {} table, so mentor hours won't be kept: {}", TABLE, e.getMessage());
        }
    }
}
