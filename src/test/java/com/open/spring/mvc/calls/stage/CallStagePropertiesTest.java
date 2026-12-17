package com.open.spring.mvc.calls.stage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Every calls.stage.* key application.properties documents binds to a field of CallStageProperties, and the
 * documented values are the field defaults, so a server whose properties file lacks a line behaves the same.
 */
class CallStagePropertiesTest {

    private static final Path PROPERTIES = Path.of("src/main/resources/application.properties");
    private static final Pattern PLACEHOLDER = Pattern.compile("^\\$\\{[A-Z0-9_]+:(.*)}$");

    private static Map<String, String> documented() throws IOException {
        Properties file = new Properties();
        try (InputStream in = Files.newInputStream(PROPERTIES)) {
            file.load(in);
        }
        Map<String, String> keys = new LinkedHashMap<>();
        for (String key : file.stringPropertyNames()) {
            if (key.startsWith("calls.stage.")) {
                String value = file.getProperty(key).trim();
                Matcher placeholder = PLACEHOLDER.matcher(value);
                keys.put(key, placeholder.matches() ? placeholder.group(1) : value);
            }
        }
        return keys;
    }

    private static CallStageProperties bindStrictly(Map<String, String> keys) {
        Binder binder = new Binder(new MapConfigurationPropertySource(keys));
        return binder.bind("calls.stage", Bindable.ofInstance(new CallStageProperties()),
                new NoUnboundElementsBindHandler(BindHandler.DEFAULT)).orElse(new CallStageProperties());
    }

    @Test
    void theDocumentedKeysBindAndAreTheDefaults() throws IOException {
        ObjectMapper json = new ObjectMapper();

        CallStageProperties bound = bindStrictly(documented());

        assertEquals(json.writeValueAsString(new CallStageProperties()), json.writeValueAsString(bound));
    }

    @Test
    void theDefaultsAreTheSafeOnes() {
        CallStageProperties defaults = new CallStageProperties();

        assertEquals(300, defaults.getSlotSeconds());
        assertEquals(5, defaults.defaultMinutes());
        assertEquals(40, defaults.getMaxLineup());
        assertEquals(CallStageProperties.FeedbackAudience.SIGNED_IN, defaults.getFeedbackAudience());
    }

    @Test
    void aMisspeltKeyIsCaught() {
        assertThrows(BindException.class, () -> bindStrictly(Map.of("calls.stage.feedback.audience", "GUESTS")));
    }

    @Test
    void theNamesTheDeploymentNotesUseBind() {
        CallStageProperties bound = bindStrictly(Map.of("calls.stage.slot-seconds", "120",
                "calls.stage.max-lineup", "12", "calls.stage.feedback-audience", "GUESTS"));

        assertEquals(120, bound.getSlotSeconds());
        assertEquals(12, bound.getMaxLineup());
        assertEquals(CallStageProperties.FeedbackAudience.GUESTS, bound.getFeedbackAudience());
    }
}
