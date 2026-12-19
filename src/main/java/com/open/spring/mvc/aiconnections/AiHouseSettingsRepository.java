package com.open.spring.mvc.aiconnections;

import java.net.URI;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Night grading and house model settings. A value an admin saved on the AI queue page wins;
 * otherwise application.properties and its deployment overrides apply. Rows are name/value pairs in
 * ai_house_settings, so a new setting needs no migration. The API key is stored encrypted and
 * is never returned. Also answers whether the night window is open, since both the grader and
 * the night run need that without depending on each other.
 */
@Repository
public class AiHouseSettingsRepository implements ApplicationRunner {
    private static final Logger logger = LoggerFactory.getLogger(AiHouseSettingsRepository.class);
    static final String KEY_CONTEXT = "house-model";
    private static final String TABLE = "ai_house_settings";

    /** Model servers offered in the settings dropdown. */
    public enum Preset {
        NONE("None (skip the house model)"),
        OLLAMA("Ollama (deprecated)"),
        VLLM("vLLM (deprecated)"),
        LLAMA_CPP("llama.cpp server (deprecated)"),
        OCS_INTELLIGENCE("OCS Intelligence"),
        CUSTOM("Custom OpenAI-compatible URL");

        private final String label;

        Preset(String label) { this.label = label; }
        public String label() { return label; }
        public boolean urlEditable() { return this != NONE; }
        public boolean requiresKey() { return this == OCS_INTELLIGENCE; }

        static Preset parse(String value) {
            try { return value == null || value.isBlank() ? null : valueOf(value.trim().toUpperCase()); }
            catch (IllegalArgumentException e) { return null; }
        }
    }

    private record Server(String url, String primaryModel, String backupModel) {
        static Server from(String url, String models) {
            String[] ids = models.split(",", -1);
            return new Server(trimSlash(url), ids[0].trim(), ids.length > 1 ? ids[1].trim() : "");
        }
    }

    /** The effective settings; {@code sources} says per field whether it was "saved" or ".env". */
    public record HouseSettings(boolean enabled, String windowStart, String windowEnd, String zone,
            Preset preset, String baseUrl, String primaryModel, String backupModel, int timeoutSeconds,
            boolean apiKeySet, Map<String, String> sources, String updatedBy, String updatedAt) {
        public List<String> models() {
            return backupModel == null || backupModel.isBlank() || backupModel.equals(primaryModel)
                    ? List.of(primaryModel) : List.of(primaryModel, backupModel);
        }
        public boolean modelConfigured() {
            return preset != Preset.NONE && baseUrl != null && !baseUrl.isBlank()
                    && primaryModel != null && !primaryModel.isBlank();
        }
        public boolean keyMissing() {
            return preset.requiresKey() && !apiKeySet;
        }
    }

    /**
     * What an admin saves. {@code apiKey} null or blank keeps the saved key; {@code clearApiKey}
     * removes it.
     */
    public record Changes(boolean enabled, String windowStart, String windowEnd, String zone, String preset,
            String baseUrl, String primaryModel, String backupModel, Integer timeoutSeconds, String apiKey,
            boolean clearApiKey) {
        @Override public String toString() { return "Changes[apiKey redacted]"; }
    }

    private final JdbcTemplate jdbc;
    private final DataSource dataSource;
    private final AiKeyCipher cipher;
    private final Map<Preset, Server> servers = new EnumMap<>(Preset.class);
    private final Map<String, String> defaults = new HashMap<>();
    private final String defaultApiKey;
    private final int defaultTimeoutSeconds;
    private Clock clock = Clock.systemUTC();
    private volatile boolean available;
    private volatile Stored cache;

    private record Stored(Map<String, String> values, String updatedBy, String updatedAt) {
    }

    public AiHouseSettingsRepository(JdbcTemplate jdbc, DataSource dataSource, AiKeyCipher cipher, Environment env) {
        this.jdbc = jdbc; this.dataSource = dataSource; this.cipher = cipher;
        this.defaultApiKey = env.getRequiredProperty("ai.house.api-key").trim();
        servers.put(Preset.NONE, new Server("", "", ""));
        servers.put(Preset.CUSTOM, new Server("", "", ""));
        servers.put(Preset.OLLAMA, new Server(env.getRequiredProperty("ai.house.ollama.url"), "", ""));
        servers.put(Preset.VLLM, new Server(env.getRequiredProperty("ai.house.vllm.url"), "", ""));
        servers.put(Preset.LLAMA_CPP, new Server(env.getRequiredProperty("ai.house.llama-cpp.url"), "", ""));
        servers.put(Preset.OCS_INTELLIGENCE, Server.from(env.getRequiredProperty("ai.house.ocs.url"),
                env.getRequiredProperty("ai.house.ocs.models")));

        String preset = env.getRequiredProperty("ai.house.preset");
        String url = env.getRequiredProperty("ai.house.url");
        String models = env.getRequiredProperty("ai.house.models");
        if (preset.isBlank()) {
            preset = url.isBlank() ? env.getRequiredProperty("ai.house.default-preset") : Preset.CUSTOM.name();
        }
        Preset selected = Preset.parse(preset);
        if (selected == null) {
            logger.warn("Unknown house preset; skipping the house model.");
            selected = Preset.NONE;
        }
        Server server = servers.get(selected);
        if (selected != Preset.NONE) {
            String baseUrl = url.isBlank() ? server.url() : trimSlash(url);
            server = models.isBlank() ? new Server(baseUrl, server.primaryModel(), server.backupModel())
                    : Server.from(baseUrl, models);
            servers.put(selected, server);
        }
        defaults.put("enabled", env.getRequiredProperty("assignments.night-grading.enabled"));
        defaults.put("window_start", env.getRequiredProperty("assignments.night-grading.start"));
        defaults.put("window_end", env.getRequiredProperty("assignments.night-grading.end"));
        defaults.put("zone", env.getRequiredProperty("assignments.night-grading.zone"));
        defaults.put("preset", selected.name());
        defaults.put("base_url", server.url());
        defaults.put("primary_model", server.primaryModel());
        defaults.put("backup_model", server.backupModel());
        defaultTimeoutSeconds = timeoutSeconds(env.getRequiredProperty("ai.house.timeout-seconds"),
                env.getRequiredProperty("ai.house.default-timeout-seconds", Integer.class));
        defaults.put("timeout_seconds", Integer.toString(defaultTimeoutSeconds));
    }

    private static int timeoutSeconds(String value, int fallback) {
        try {
            int seconds = Integer.parseInt(value.trim());
            if (seconds > 0) return seconds;
        } catch (NumberFormatException e) {
            // Invalid overrides should not stop grading with the server default.
        }
        logger.warn("Invalid house timeout; using {} seconds.", fallback);
        return fallback;
    }

    @Override
    public void run(ApplicationArguments args) {
        try (Connection connection = dataSource.getConnection()) {
            String quote = connection.getMetaData().getDatabaseProductName().equalsIgnoreCase("MySQL") ? "`" : "\"";
            jdbc.execute("CREATE TABLE IF NOT EXISTS " + quote + TABLE + quote
                    + " (name varchar(64) NOT NULL PRIMARY KEY, setting_value text,"
                    + " updated_by varchar(255), updated_at varchar(40))");
            available = true;
            cache = null;
        } catch (SQLException | DataAccessException e) {
            logger.error("Night grading settings storage unavailable; server defaults are used.");
        }
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    public boolean isStorageAvailable() {
        return available;
    }

    public HouseSettings current() {
        Stored stored = load();
        Map<String, String> sources = new LinkedHashMap<>();
        java.util.function.Function<String, String> value = name -> {
            String saved = stored.values().get(name);
            sources.put(name, saved != null ? "saved" : ".env");
            return saved != null ? saved : defaults.get(name);
        };
        Preset preset = Preset.parse(value.apply("preset"));
        int timeout = timeoutSeconds(value.apply("timeout_seconds"), defaultTimeoutSeconds);
        boolean keySaved = stored.values().get("api_key") != null;
        sources.put("api_key", keySaved ? "saved" : ".env");
        return new HouseSettings(!"false".equalsIgnoreCase(String.valueOf(value.apply("enabled")).trim()),
                value.apply("window_start"), value.apply("window_end"), value.apply("zone"),
                preset == null ? Preset.NONE : preset, trimSlash(value.apply("base_url")),
                blankToEmpty(value.apply("primary_model")), blankToEmpty(value.apply("backup_model")),
                timeout, keySaved || !defaultApiKey.isEmpty(), sources, stored.updatedBy(), stored.updatedAt());
    }

    /** The house server's API key in plain text, or "" when none is set. Never log or return it. */
    String apiKey() {
        String saved = load().values().get("api_key");
        if (saved == null) {
            return defaultApiKey;
        }
        try {
            return cipher.decrypt(KEY_CONTEXT, saved);
        } catch (AiConnectionException e) {
            logger.warn("Saved house model API key could not be decrypted; check AI_KEY_ENCRYPTION_KEY.");
            return "";
        }
    }

    /** True while the night grading window is open (and night grading is enabled). */
    public boolean isNightWindowOpen() {
        HouseSettings settings = current();
        return settings.enabled() && isInWindow(settings, clock.instant());
    }

    /** When the current or next window ends, for queue ETAs. */
    public Instant nightWindowEnd() {
        HouseSettings settings = current();
        try {
            ZoneId zone = ZoneId.of(settings.zone());
            LocalTime end = LocalTime.parse(settings.windowEnd());
            var now = clock.instant().atZone(zone);
            var candidate = now.with(end);
            return (candidate.isAfter(now) ? candidate : candidate.plusDays(1)).toInstant();
        } catch (DateTimeException e) {
            return clock.instant();
        }
    }

    static boolean isInWindow(HouseSettings settings, Instant instant) {
        try {
            LocalTime start = LocalTime.parse(settings.windowStart());
            LocalTime end = LocalTime.parse(settings.windowEnd());
            LocalTime now = instant.atZone(ZoneId.of(settings.zone())).toLocalTime();
            if (start.equals(end)) {
                return false;
            }
            return start.isBefore(end)
                    ? !now.isBefore(start) && now.isBefore(end)
                    : !now.isBefore(start) || now.isBefore(end); // Crosses midnight.
        } catch (DateTimeException e) {
            return false;
        }
    }

    /** Null when the changes are valid, otherwise a message for the admin. */
    public static String validate(Changes changes) {
        if (changes == null) {
            return "Settings are required.";
        }
        try {
            if (LocalTime.parse(changes.windowStart()).equals(LocalTime.parse(changes.windowEnd()))) {
                return "The window start and end must differ.";
            }
        } catch (DateTimeParseException | NullPointerException e) {
            return "Window times must look like 22:00.";
        }
        try {
            ZoneId.of(changes.zone());
        } catch (DateTimeException | NullPointerException e) {
            return "Unknown time zone.";
        }
        Preset preset = Preset.parse(changes.preset());
        if (preset == null) {
            return "Choose a model server from the list.";
        }
        if (changes.timeoutSeconds() == null || changes.timeoutSeconds() < 30 || changes.timeoutSeconds() > 3600) {
            return "Timeout must be between 30 and 3600 seconds.";
        }
        if (preset == Preset.NONE) {
            return null;
        }
        if (!isHttpUrl(changes.baseUrl())) {
            return "The server URL must start with http:// or https://.";
        }
        if (changes.primaryModel() == null || changes.primaryModel().isBlank()) {
            return "Choose a primary model (use Test connection to list them).";
        }
        return null;
    }

    static boolean isHttpUrl(String url) {
        try {
            URI uri = URI.create(url.trim());
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && !uri.getHost().isBlank();
        } catch (IllegalArgumentException | NullPointerException e) {
            return false;
        }
    }

    /** Saves validated changes. Refuses a new API key when AI_KEY_ENCRYPTION_KEY is not set. */
    @Transactional
    public void save(Changes changes, String updatedBy) {
        String error = validate(changes);
        if (error != null) {
            throw new AiConnectionException(400, "NIGHT_SETTINGS_INVALID", error);
        }
        requireAvailable();
        String newKey = changes.apiKey() == null || changes.apiKey().isBlank() ? null
                : cipher.isAvailable() ? cipher.encrypt(KEY_CONTEXT, changes.apiKey().trim()) : null;
        if (changes.apiKey() != null && !changes.apiKey().isBlank() && newKey == null) {
            throw new AiConnectionException(409, "AI_KEY_ENCRYPTION_UNAVAILABLE",
                    "An API key can't be saved until AI_KEY_ENCRYPTION_KEY is set on the server. Other settings were not saved.");
        }
        Preset preset = Preset.parse(changes.preset());
        Map<String, String> values = new LinkedHashMap<>();
        values.put("enabled", String.valueOf(changes.enabled()));
        values.put("window_start", LocalTime.parse(changes.windowStart()).toString());
        values.put("window_end", LocalTime.parse(changes.windowEnd()).toString());
        values.put("zone", changes.zone().trim());
        values.put("preset", preset.name());
        values.put("base_url", preset == Preset.NONE ? "" : trimSlash(changes.baseUrl()));
        values.put("primary_model", preset == Preset.NONE ? "" : blankToEmpty(changes.primaryModel()));
        values.put("backup_model", preset == Preset.NONE ? "" : blankToEmpty(changes.backupModel()));
        values.put("timeout_seconds", String.valueOf(changes.timeoutSeconds()));
        try {
            values.forEach((name, value) -> upsert(name, value, updatedBy));
            if (changes.clearApiKey()) {
                jdbc.update("DELETE FROM " + TABLE + " WHERE name = 'api_key'");
            } else if (newKey != null) {
                upsert("api_key", newKey, updatedBy);
            }
        } catch (DataAccessException e) {
            throw unavailable();
        } finally {
            cache = null;
        }
        logger.info("Night grading settings saved by {}: enabled={} window={}-{} {} preset={} models={}",
                updatedBy, changes.enabled(), changes.windowStart(), changes.windowEnd(), changes.zone(),
                preset, values.get("primary_model") + "," + values.get("backup_model"));
    }

    /** Removes every saved value, so the server defaults apply again. */
    public void reset(String updatedBy) {
        requireAvailable();
        try {
            jdbc.update("DELETE FROM " + TABLE);
        } catch (DataAccessException e) {
            throw unavailable();
        } finally {
            cache = null;
        }
        logger.info("Night grading settings reset to defaults by {}", updatedBy);
    }

    private void upsert(String name, String value, String updatedBy) {
        String time = Instant.now().toString();
        if (jdbc.update("UPDATE " + TABLE + " SET setting_value = ?, updated_by = ?, updated_at = ? WHERE name = ?",
                value, updatedBy, time, name) == 0) {
            jdbc.update("INSERT INTO " + TABLE + " (name, setting_value, updated_by, updated_at) VALUES (?, ?, ?, ?)",
                    name, value, updatedBy, time);
        }
    }

    private Stored load() {
        Stored stored = cache;
        if (stored != null) {
            return stored;
        }
        if (!available) {
            return new Stored(Map.of(), null, null);
        }
        Map<String, String> values = new HashMap<>();
        String[] latest = new String[2];
        try {
            jdbc.query("SELECT name, setting_value, updated_by, updated_at FROM " + TABLE, rs -> {
                values.put(rs.getString(1), rs.getString(2));
                String at = rs.getString(4);
                if (at != null && (latest[1] == null || at.compareTo(latest[1]) > 0)) {
                    latest[0] = rs.getString(3);
                    latest[1] = at;
                }
            });
        } catch (DataAccessException e) {
            logger.warn("Night grading settings could not be read; using server defaults.");
            return new Stored(Map.of(), null, null);
        }
        stored = new Stored(Map.copyOf(values), latest[0], latest[1]);
        cache = stored;
        return stored;
    }

    /** The preset list for the dropdown. */
    public List<Map<String, Object>> presets() {
        return Arrays.stream(Preset.values()).map(preset -> {
            Server server = servers.get(preset);
            return Map.<String, Object>of("id", preset.name(), "label", preset.label(), "url", server.url(),
                    "primaryModel", server.primaryModel(), "backupModel", server.backupModel(),
                    "urlEditable", preset.urlEditable(), "requiresKey", preset.requiresKey());
        }).toList();
    }

    private void requireAvailable() {
        if (!available) {
            throw unavailable();
        }
    }

    private static AiConnectionException unavailable() {
        return new AiConnectionException(503, "NIGHT_SETTINGS_UNAVAILABLE",
                "Night grading settings storage is unavailable; the server defaults are in use.");
    }

    private static String trimSlash(String url) {
        String value = blankToEmpty(url);
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static String blankToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
