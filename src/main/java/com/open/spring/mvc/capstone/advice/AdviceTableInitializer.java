package com.open.spring.mvc.capstone.advice;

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
 * Creates the advice receipts tables when calls are on: capstone_advice (a mentor's advice to a team), its
 * receipts (commits that answer it), each team's public repo and each mentor's opt-in. Only missing tables
 * are created; times are epoch milliseconds so the statements run on SQLite and MySQL.
 */
@Component
public class AdviceTableInitializer {

    static final String ADVICE = "capstone_advice";
    static final String RECEIPTS = "capstone_advice_receipt";
    static final String REPOS = "capstone_advice_repo";
    static final String OPT_INS = "capstone_advice_opt_in";

    private static final Logger logger = LoggerFactory.getLogger(AdviceTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final CallsProperties properties;

    public AdviceTableInitializer(JdbcTemplate jdbcTemplate, CallsProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    @Bean
    public ApplicationRunner createAdviceTables() {
        return args -> {
            if (properties.isEnabled()) {
                initialize();
            }
        };
    }

    void initialize() {
        boolean mySql = CallTables.isMySql(jdbcTemplate);
        create(ADVICE, "CREATE TABLE IF NOT EXISTS " + ADVICE + " ("
                + CallTables.idColumn(mySql) + ", "
                + "group_id BIGINT NOT NULL, "
                + "mentor_uid VARCHAR(255) NOT NULL, "
                + "mentor_name VARCHAR(255) NOT NULL, "
                + "text VARCHAR(300) NOT NULL, "
                + "created_at BIGINT NOT NULL)");
        create(RECEIPTS, "CREATE TABLE IF NOT EXISTS " + RECEIPTS + " ("
                + CallTables.idColumn(mySql) + ", "
                + "advice_id BIGINT NOT NULL, "
                + "sha VARCHAR(40) NOT NULL, "
                + "url VARCHAR(300), "
                + "message VARCHAR(200), "
                + "author VARCHAR(100), "
                + "committed_at BIGINT, "
                + "added_by_uid VARCHAR(255), "
                + "created_at BIGINT NOT NULL, "
                + "UNIQUE (advice_id, sha))");
        create(REPOS, "CREATE TABLE IF NOT EXISTS " + REPOS + " ("
                + "group_id BIGINT NOT NULL PRIMARY KEY, "
                + "repo VARCHAR(140) NOT NULL, "
                + "set_by_uid VARCHAR(255) NOT NULL, "
                + "updated_at BIGINT NOT NULL)");
        create(OPT_INS, "CREATE TABLE IF NOT EXISTS " + OPT_INS + " ("
                + "uid VARCHAR(255) NOT NULL PRIMARY KEY, "
                + "opted_in INTEGER NOT NULL, "
                + "updated_at BIGINT NOT NULL)");
    }

    private void create(String table, String statement) {
        try {
            jdbcTemplate.execute(statement);
        } catch (DataAccessException e) {
            // The rest of Spring keeps running; /api/advice answers 503 CALLS_UNAVAILABLE until it exists.
            logger.error("Could not create the {} table, so advice receipts won't work: {}", table, e.getMessage());
        }
    }
}
