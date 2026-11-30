package com.open.spring.mvc.savedmessages;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/**
 * Creates saved_message, the table behind {@link SavedMessage}: idempotent SQL on every boot,
 * since Hibernate runs with ddl-auto=none. Unquoted, so it runs on SQLite and on MySQL. A
 * person saves a message at most once (the unique key), and their rows go with them.
 */
@Component
@RequiredArgsConstructor
public class SavedMessageTableInitializer {

    static final String TABLE = "saved_message";

    private static final Logger logger = LoggerFactory.getLogger(SavedMessageTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;

    @Bean
    public ApplicationRunner createSavedMessageTable() {
        return args -> initialize();
    }

    void initialize() {
        boolean mySql = isMySql();
        String id = mySql ? "id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY" : "id INTEGER PRIMARY KEY AUTOINCREMENT";
        String timestamp = mySql ? "DATETIME(6)" : "TIMESTAMP";
        try {
            jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS " + TABLE + " ("
                    + id + ", "
                    + "person_id BIGINT NOT NULL, "
                    + "chat_type VARCHAR(8) NOT NULL, "
                    + "chat_id BIGINT NOT NULL, "
                    + "message_id VARCHAR(64) NOT NULL, "
                    + "excerpt VARCHAR(" + SavedMessage.MAX_EXCERPT + "), "
                    + "sender_name VARCHAR(" + SavedMessage.MAX_NAME + "), "
                    + "chat_name VARCHAR(" + SavedMessage.MAX_NAME + "), "
                    + "saved_at " + timestamp + ", "
                    + "CONSTRAINT uk_saved_message UNIQUE (person_id, chat_type, chat_id, message_id), "
                    + "CONSTRAINT fk_saved_message_person FOREIGN KEY (person_id) "
                    + "REFERENCES person (id) ON DELETE CASCADE)");
        } catch (DataAccessException e) {
            logger.warn("Could not create the {} table: {}", TABLE, e.getMessage());
        }
    }

    private boolean isMySql() {
        try {
            String product = jdbcTemplate.execute(
                    (ConnectionCallback<String>) connection -> connection.getMetaData().getDatabaseProductName());
            String name = product == null ? "" : product.toLowerCase();
            return name.contains("mysql") || name.contains("mariadb");
        } catch (DataAccessException e) {
            return false;
        }
    }
}
