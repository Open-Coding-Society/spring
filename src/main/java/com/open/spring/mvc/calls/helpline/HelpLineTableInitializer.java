package com.open.spring.mvc.calls.helpline;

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
 * Creates help_request_teams when calls are on: the calls-owned link from a Help Desk request to the
 * capstone team it is for. Help Desk's own table is never changed. Times are epoch milliseconds so the
 * statement runs on SQLite and MySQL; a request is on one team's line at most (its unique key).
 */
@Component
public class HelpLineTableInitializer {

    static final String TABLE = "help_request_teams";

    private static final Logger logger = LoggerFactory.getLogger(HelpLineTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final CallsProperties properties;

    public HelpLineTableInitializer(JdbcTemplate jdbcTemplate, CallsProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    @Bean
    public ApplicationRunner createHelpLineTable() {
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
                    + "request_id VARCHAR(36) NOT NULL UNIQUE, "
                    + "group_id BIGINT NOT NULL, "
                    + "group_name VARCHAR(255) NOT NULL, "
                    + "course VARCHAR(32), "
                    + "linked_by_uid VARCHAR(255) NOT NULL, "
                    + "linked_at BIGINT NOT NULL, "
                    + "visit_by_uid VARCHAR(255), "
                    + "visit_by_name VARCHAR(255), "
                    + "visit_at BIGINT)");
        } catch (DataAccessException e) {
            // The rest of Spring keeps running; the help line answers 503 CALLS_UNAVAILABLE until it exists.
            logger.error("Could not create the {} table, so the help line won't work: {}", TABLE, e.getMessage());
        }
    }
}
