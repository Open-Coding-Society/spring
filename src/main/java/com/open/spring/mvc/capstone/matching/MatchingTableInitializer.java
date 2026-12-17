package com.open.spring.mvc.capstone.matching;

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
 * Creates the match night tables when calls are on: each ranking sheet (a mentor's of teams, a team's of
 * mentors, per event) and each pair staff confirmed. Only missing tables are created; times are epoch
 * milliseconds and rankings are JSON text, so the statements run on SQLite and MySQL.
 */
@Component
public class MatchingTableInitializer {

    static final String SHEETS = "capstone_match_sheet";
    static final String CONFIRMED = "capstone_match_confirmed";

    private static final Logger logger = LoggerFactory.getLogger(MatchingTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final CallsProperties properties;

    public MatchingTableInitializer(JdbcTemplate jdbcTemplate, CallsProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    @Bean
    public ApplicationRunner createMatchingTables() {
        return args -> {
            if (properties.isEnabled()) {
                initialize();
            }
        };
    }

    void initialize() {
        boolean mySql = CallTables.isMySql(jdbcTemplate);
        create(SHEETS, "CREATE TABLE IF NOT EXISTS " + SHEETS + " ("
                + CallTables.idColumn(mySql) + ", "
                + "event_slug VARCHAR(64) NOT NULL, "
                + "side VARCHAR(8) NOT NULL, "
                + "owner_key VARCHAR(255) NOT NULL, "
                + "ranking TEXT NOT NULL, "
                + "updated_by_uid VARCHAR(255) NOT NULL, "
                + "updated_at BIGINT NOT NULL, "
                + "UNIQUE (event_slug, side, owner_key))");
        create(CONFIRMED, "CREATE TABLE IF NOT EXISTS " + CONFIRMED + " ("
                + CallTables.idColumn(mySql) + ", "
                + "event_slug VARCHAR(64) NOT NULL, "
                + "project VARCHAR(255) NOT NULL, "
                + "mentor_uid VARCHAR(255) NOT NULL, "
                + "confirmed_by_uid VARCHAR(255) NOT NULL, "
                + "status VARCHAR(16) NOT NULL, "
                + "confirmed_at BIGINT NOT NULL, "
                + "UNIQUE (event_slug, project, mentor_uid))");
    }

    private void create(String table, String statement) {
        try {
            jdbcTemplate.execute(statement);
        } catch (DataAccessException e) {
            // The rest of Spring keeps running; /api/matching answers 503 CALLS_UNAVAILABLE until it exists.
            logger.error("Could not create the {} table, so match night won't work: {}", table, e.getMessage());
        }
    }
}
