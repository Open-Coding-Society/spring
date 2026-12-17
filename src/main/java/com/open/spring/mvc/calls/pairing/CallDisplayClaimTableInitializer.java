package com.open.spring.mvc.calls.pairing;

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
 * Creates call_display_claim, the table behind {@link CallDisplayClaimEntity}, when calls are on, the same
 * way CallRoomTableInitializer creates call_room: one statement that SQLite and MySQL both read, safe to
 * run on every boot.
 */
@Component
public class CallDisplayClaimTableInitializer {

    static final String TABLE = "call_display_claim";

    private static final Logger logger = LoggerFactory.getLogger(CallDisplayClaimTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final CallsProperties properties;

    public CallDisplayClaimTableInitializer(JdbcTemplate jdbcTemplate, CallsProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    @Bean
    public ApplicationRunner createCallDisplayClaimTable() {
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
                    + "code_hash VARCHAR(64) NOT NULL, "
                    + "secret_hash VARCHAR(64) NOT NULL UNIQUE, "
                    + "code_expires_at " + timestamp + " NOT NULL, "
                    + "claimed_by_uid VARCHAR(255), "
                    + "context_type VARCHAR(16), "
                    + "context_key VARCHAR(64), "
                    + "name VARCHAR(60), "
                    + "claimed_at " + timestamp + ", "
                    + "expires_at " + timestamp + ", "
                    + "revoked_at " + timestamp + ", "
                    + "created_at " + timestamp + " NOT NULL)");
        } catch (DataAccessException e) {
            // The rest of Spring keeps running; the pairing routes answer 503 CALLS_UNAVAILABLE.
            logger.error("Could not create the {} table, so TVs can't be paired: {}", TABLE, e.getMessage());
        }
    }
}
