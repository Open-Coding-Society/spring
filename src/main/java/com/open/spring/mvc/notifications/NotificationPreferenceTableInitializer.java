package com.open.spring.mvc.notifications;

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
 * Creates notification_preference, the table behind {@link NotificationPreference}. Hibernate
 * runs with ddl-auto=none, so like PushSubscriptionTableInitializer this is idempotent SQL run
 * on every boot, unquoted so it runs on SQLite and on MySQL. Nothing changes the person table.
 */
@Component
@RequiredArgsConstructor
public class NotificationPreferenceTableInitializer {

    static final String TABLE = "notification_preference";

    private static final Logger logger = LoggerFactory.getLogger(NotificationPreferenceTableInitializer.class);

    private final JdbcTemplate jdbcTemplate;

    @Bean
    public ApplicationRunner createNotificationPreferenceTable() {
        return args -> initialize();
    }

    void initialize() {
        boolean mySql = isMySql();
        String id = mySql ? "id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY" : "id INTEGER PRIMARY KEY AUTOINCREMENT";
        String timestamp = mySql ? "DATETIME(6)" : "TIMESTAMP";
        // BOOLEAN on both: MySQL reads it as TINYINT(1), SQLite as a 0/1 number.
        String bool = "BOOLEAN";
        try {
            jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS " + TABLE + " ("
                    + id + ", "
                    + "person_id BIGINT NOT NULL, "
                    + "phone_number VARCHAR(" + NotificationPreference.MAX_PHONE + "), "
                    + "sms_carrier VARCHAR(32), "
                    + "email_enabled " + bool + " NOT NULL DEFAULT TRUE, "
                    + "sms_enabled " + bool + " NOT NULL DEFAULT TRUE, "
                    + "snooze_until " + timestamp + ", "
                    + "status_emoji VARCHAR(" + NotificationPreference.MAX_STATUS_EMOJI + "), "
                    + "status_text VARCHAR(" + NotificationPreference.MAX_STATUS_TEXT + "), "
                    + "status_expires_at " + timestamp + ", "
                    + "updated_at " + timestamp + ", "
                    + "CONSTRAINT uk_notification_preference_person UNIQUE (person_id), "
                    + "CONSTRAINT fk_notification_preference_person FOREIGN KEY (person_id) "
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
