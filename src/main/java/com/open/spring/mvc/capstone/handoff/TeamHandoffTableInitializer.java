package com.open.spring.mvc.capstone.handoff;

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
 * Creates capstone_handoff, one row per team, when calls are on. The schema runs on SQLite and MySQL alike and
 * ddl-auto is off, so the table is made here, once per boot, keeping the rows already in it. Times are epoch
 * milliseconds, which read the same on both.
 */
@Component
public class TeamHandoffTableInitializer {

    static final String TABLE = "capstone_handoff";

    private static final Logger logger = LoggerFactory.getLogger(TeamHandoffTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final CallsProperties properties;

    public TeamHandoffTableInitializer(JdbcTemplate jdbcTemplate, CallsProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    @Bean
    public ApplicationRunner createCapstoneHandoffTable() {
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
                    + "group_id BIGINT NOT NULL UNIQUE, "
                    + "works TEXT, "
                    + "next_steps TEXT, "
                    + "gotchas TEXT, "
                    + "links TEXT, "
                    + "updated_by_uid VARCHAR(255) NOT NULL, "
                    + "updated_by_name VARCHAR(255), "
                    + "updated_at BIGINT NOT NULL, "
                    + "inherited_by_group_id BIGINT, "
                    + "linked_by_uid VARCHAR(255), "
                    + "linked_at BIGINT)");
        } catch (DataAccessException e) {
            // The rest of Spring keeps running; /api/capstone/handoff answers 503 CALLS_UNAVAILABLE where it needs the table.
            logger.error("Could not create the {} table, so team handoffs won't work: {}", TABLE, e.getMessage());
        }
    }
}
