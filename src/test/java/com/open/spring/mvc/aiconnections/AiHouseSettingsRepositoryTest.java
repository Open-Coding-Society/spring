package com.open.spring.mvc.aiconnections;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.env.MockEnvironment;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.aiconnections.AiHouseSettingsRepository.Changes;
import com.open.spring.mvc.aiconnections.AiHouseSettingsRepository.Preset;
import com.open.spring.system.ApplicationProperties;
import static org.junit.jupiter.api.Assertions.*;

/** The house server settings: deployment defaults, what an admin saves, the API key, and the night window. */
class AiHouseSettingsRepositoryTest {
    private SingleConnectionDataSource source;
    private AiHouseSettingsRepository settings;

    @BeforeEach void setup() {
        source = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        settings = settings(ApplicationProperties.environment());
    }
    @AfterEach void close() { source.destroy(); }

    private AiHouseSettingsRepository settings(MockEnvironment environment) {
        var repository = new AiHouseSettingsRepository(new JdbcTemplate(source), source,
            new AiKeyCipher(Base64.getEncoder().encodeToString(new byte[32])), environment);
        repository.run(null);
        return repository;
    }
    private static Changes changes(String preset, String url, String apiKey, boolean clearApiKey) {
        return new Changes(true, "22:00", "06:00", "America/Los_Angeles", preset, url, 900, apiKey, clearApiKey);
    }

    @Test void aUrlWithoutAPresetSelectsACustomServer() {
        var fromEnv = settings(ApplicationProperties.environment().withProperty("AI_HOUSE_URL", "http://gpu.test/v1")
                .withProperty("AI_HOUSE_API_KEY", "env-key"));
        var current = fromEnv.current();
        assertEquals(Preset.CUSTOM, current.preset());
        assertEquals("http://gpu.test/v1", current.baseUrl());
        assertTrue(current.apiKeySet());
        assertEquals("env-key", fromEnv.apiKey());
    }
    @Test void withoutAUrlTheDefaultIsOcsWithItsKey() {
        var env = ApplicationProperties.environment();
        var current = settings(env).current();
        assertEquals(Preset.OCS_INTELLIGENCE, current.preset());
        assertEquals(env.getRequiredProperty("ai.house.ocs.url"), current.baseUrl());
        assertTrue(current.keyMissing());
        assertFalse(settings(env.withProperty("AI_HOUSE_API_KEY", "k")).current().keyMissing());
    }
    @Test void aDeploymentCanMoveOcsAndOverrideTheSchedule() {
        var env = ApplicationProperties.environment().withProperty("AI_HOUSE_PRESET", "ocs_intelligence")
                .withProperty("AI_HOUSE_URL", "https://gpu.test/v1/")
                .withProperty("NIGHT_GRADING_ENABLED", "false").withProperty("AI_HOUSE_TIMEOUT_SECONDS", "75");
        var current = settings(env).current();
        assertEquals(Preset.OCS_INTELLIGENCE, current.preset());
        assertEquals("https://gpu.test/v1", current.baseUrl());
        assertFalse(current.enabled());
        assertEquals(75, current.timeoutSeconds());
    }
    @Test void retiredModelListsAreIgnoredWithAWarning() {
        var logger = (Logger) LoggerFactory.getLogger(AiHouseSettingsRepository.class);
        var appender = new ListAppender<ILoggingEvent>();
        Level previous = logger.getLevel();
        appender.start(); logger.addAppender(appender); logger.setLevel(Level.WARN);
        try {
            // .env is read as a properties file, so its AI_HOUSE_MODELS keeps that name.
            var current = settings(ApplicationProperties.environment().withProperty("AI_HOUSE_MODELS", "qwen3.8:27b")
                    .withProperty("ai.house.ocs.models", "qwen3.8:27b,bonsai2.5:27b")).current();
            assertEquals(Preset.OCS_INTELLIGENCE, current.preset());
            assertTrue(appender.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
                    && event.getFormattedMessage().contains("AI_HOUSE_MODELS")
                    && event.getFormattedMessage().contains("ai.house.ocs.models")
                    && event.getFormattedMessage().contains("/models")));
        } finally {
            logger.detachAppender(appender); logger.setLevel(previous); appender.stop();
        }
    }
    @Test void savedSettingsWinOverDefaultsAndResetRestoresThem() {
        var defaults = settings.current();
        settings.save(changes("CUSTOM", "http://gpu.test:11434/v1/", null, false), "toby");
        var current = settings.current();
        assertEquals("http://gpu.test:11434/v1", current.baseUrl());
        assertEquals("saved", current.sources().get("base_url"));
        assertEquals("toby", current.updatedBy());
        settings.reset("toby");
        assertEquals(defaults, settings.current());
    }
    @Test void presetUrlIsADefaultTheAdminCanChange() {
        // In Docker, localhost is the container, so the preset's URL must not be forced.
        settings.save(changes("OLLAMA", "http://gpu.test:11434/v1/", null, false), "toby");
        assertEquals("http://gpu.test:11434/v1", settings.current().baseUrl());
        settings.save(changes("NONE", "http://ignored.test/v1", null, false), "toby");
        assertEquals("", settings.current().baseUrl());
        assertFalse(settings.current().serverConfigured());
    }
    @Test void apiKeyIsStoredEncryptedAndNeverInTheSettings() throws Exception {
        settings.save(changes("CUSTOM", "http://gpu.test/v1", "secret-key", false), "toby");
        String stored = new JdbcTemplate(source).queryForObject(
            "SELECT setting_value FROM ai_house_settings WHERE name = 'api_key'", String.class);
        assertFalse(stored.contains("secret-key"));
        assertEquals("secret-key", settings.apiKey());
        assertTrue(settings.current().apiKeySet());
        assertFalse(new ObjectMapper().writeValueAsString(settings.current()).contains("secret-key"));
        assertFalse(changes("CUSTOM", "http://gpu.test/v1", "secret-key", false).toString().contains("secret-key"));
        settings.save(changes("CUSTOM", "http://gpu.test/v1", "", false), "toby");
        assertEquals("secret-key", settings.apiKey()); // Blank keeps it.
        settings.save(changes("CUSTOM", "http://gpu.test/v1", null, true), "toby");
        assertEquals("", settings.apiKey());
    }
    @Test void keyIsRefusedWithoutAnEncryptionKey() {
        var noCipher = new AiHouseSettingsRepository(new JdbcTemplate(source), source, new AiKeyCipher(""),
            ApplicationProperties.environment());
        noCipher.run(null);
        var e = assertThrows(AiConnectionException.class,
            () -> noCipher.save(changes("CUSTOM", "http://gpu.test/v1", "secret", false), "toby"));
        assertEquals(409, e.getStatus());
        assertEquals(".env", noCipher.current().sources().get("base_url")); // Other settings were not saved.
    }
    @Test void validationRejectsBadInput() {
        assertNotNull(AiHouseSettingsRepository.validate(changes("CUSTOM", "ftp://x", null, false)));
        assertNotNull(AiHouseSettingsRepository.validate(changes("CUSTOM", "bad URL", null, false)));
        assertNotNull(AiHouseSettingsRepository.validate(changes("BOGUS", "", null, false)));
        assertNotNull(AiHouseSettingsRepository.validate(new Changes(true, "25:00", "06:00", "UTC", "NONE", "", 900, null, false)));
        assertNotNull(AiHouseSettingsRepository.validate(new Changes(true, "22:00", "22:00", "UTC", "NONE", "", 900, null, false)));
        assertNotNull(AiHouseSettingsRepository.validate(new Changes(true, "22:00", "06:00", "Mars/Base", "NONE", "", 900, null, false)));
        assertNotNull(AiHouseSettingsRepository.validate(new Changes(true, "22:00", "06:00", "UTC", "NONE", "", 5, null, false)));
        // No model names are asked for: the server's list decides.
        assertNull(AiHouseSettingsRepository.validate(changes("CUSTOM", "http://x/v1", null, false)));
        assertNull(AiHouseSettingsRepository.validate(changes("NONE", "", null, false)));
        assertThrows(AiConnectionException.class, () -> settings.save(changes("CUSTOM", "ftp://x", null, false), "toby"));
    }
    @Test void windowCrossesMidnightAndCanBeDisabled() {
        var current = settings.current(); // 22:00-06:00 Los Angeles
        assertTrue(AiHouseSettingsRepository.isInWindow(current, at("2026-11-18T23:30:00-08:00")));
        assertTrue(AiHouseSettingsRepository.isInWindow(current, at("2026-11-19T05:59:00-08:00")));
        assertFalse(AiHouseSettingsRepository.isInWindow(current, at("2026-11-19T06:00:00-08:00")));
        assertFalse(AiHouseSettingsRepository.isInWindow(current, at("2026-11-18T12:00:00-08:00")));
        assertTrue(AiHouseSettingsRepository.isInWindow(current, at("2026-11-18T22:00:00-08:00")));
        settings.setClock(Clock.fixed(at("2026-11-18T23:30:00-08:00"), ZoneOffset.UTC));
        assertTrue(settings.isNightWindowOpen());
        settings.save(new Changes(false, "22:00", "06:00", "America/Los_Angeles", "NONE", "", 900, null, false), "toby");
        assertFalse(settings.isNightWindowOpen());
    }
    @Test void sameDayWindowWorksToo() {
        settings.save(new Changes(true, "01:00", "05:00", "UTC", "NONE", "", 900, null, false), "toby");
        assertTrue(AiHouseSettingsRepository.isInWindow(settings.current(), at("2026-11-18T03:00:00Z")));
        assertFalse(AiHouseSettingsRepository.isInWindow(settings.current(), at("2026-11-18T06:00:00Z")));
    }

    private static Instant at(String time) {
        return OffsetDateTime.parse(time).toInstant();
    }
}
