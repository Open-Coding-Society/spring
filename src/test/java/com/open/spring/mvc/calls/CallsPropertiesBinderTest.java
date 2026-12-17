package com.open.spring.mvc.calls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.agenda.CallAgendaProperties;
import com.open.spring.mvc.calls.captions.CallCaptionsSettings;
import com.open.spring.mvc.calls.code.CallCodeSettings;
import com.open.spring.mvc.calls.pointer.CallPointerSettings;
import com.open.spring.mvc.calls.roomnotes.CallRoomNotesSettings;
import com.open.spring.mvc.calls.video.CallVideoRate;
import com.open.spring.mvc.calls.video.CallVideoSettings;
import com.open.spring.mvc.calls.wall.CallWallSettings;

/**
 * Every calls.* key application.properties documents binds to a field of CallsProperties or
 * CallPolicySettings (a key spelt calls.display.pairing.enabled instead of pairing-enabled would be
 * ignored without a word otherwise), and the documented values are the field defaults, so a server
 * whose properties file lacks a line behaves the same.
 */
class CallsPropertiesBinderTest {

    private static final Path PROPERTIES = Path.of("src/main/resources/application.properties");
    // ${NAME:default} -> default, as Spring resolves it when NAME isn't set.
    private static final Pattern PLACEHOLDER = Pattern.compile("^\\$\\{[A-Z0-9_]+:(.*)}$");

    // These calls.* keys bind to their own features' classes (the agenda, the in-call tools), so the calls.* set
    // leaves them out.
    private static final List<String> ELSEWHERE = List.of("calls.agenda.", "calls.captions.", "calls.pointer.",
            "calls.code.", "calls.notes.", "calls.wall.", "calls.video.", "calls.relay.video-per-second");

    private static Map<String, String> documented(String prefix, boolean policy) throws IOException {
        Properties file = new Properties();
        try (InputStream in = Files.newInputStream(PROPERTIES)) {
            file.load(in);
        }
        Map<String, String> keys = new LinkedHashMap<>();
        for (String key : file.stringPropertyNames()) {
            boolean elsewhere = ELSEWHERE.stream().anyMatch(other -> key.startsWith(other) && !prefix.startsWith(other));
            if (!key.startsWith(prefix) || key.startsWith("calls.policy.") != policy || elsewhere) {
                continue;
            }
            String value = file.getProperty(key).trim();
            Matcher placeholder = PLACEHOLDER.matcher(value);
            keys.put(key, placeholder.matches() ? placeholder.group(1) : value);
        }
        return keys;
    }

    private static <T> T bindStrictly(Map<String, String> keys, String name, T target) {
        Binder binder = new Binder(new MapConfigurationPropertySource(keys));
        return binder.bind(name, Bindable.ofInstance(target), new NoUnboundElementsBindHandler(BindHandler.DEFAULT))
                .orElse(target);
    }

    private static String json(Object settings) throws IOException {
        return new ObjectMapper().writeValueAsString(settings);
    }

    @Test
    void everyDocumentedCallsKeyBindsToAField() throws IOException {
        Map<String, String> calls = documented("calls.", false);
        Map<String, String> policy = documented("calls.policy.", true);
        assertThat(calls).containsKeys("calls.enabled", "calls.display.pairing-enabled", "calls.display.claim-hours",
                "calls.feed.min-poll-seconds", "calls.displays.pass-poll-seconds", "calls.relay.hand-per-second",
                "calls.school-timezone", "calls.trusted-proxies");

        bindStrictly(calls, "calls", new CallsProperties());
        bindStrictly(policy, "calls.policy", new CallPolicySettings());
        assertThat(documented("calls.agenda.", false)).containsKeys("calls.agenda.max-sections", "calls.agenda.max-minutes");
        bindStrictly(documented("calls.agenda.", false), "calls.agenda", new CallAgendaProperties());
        assertThat(documented("calls.notes.", false)).containsKeys("calls.notes.enabled", "calls.notes.retention-days");
        inCallTools();
    }

    // The in-call tools' settings, each bound strictly to its own class: [prefix, name, class instance].
    private static List<Object[]> inCallToolsSettings() {
        return List.of(new Object[] {"calls.captions.", "calls.captions", new CallCaptionsSettings()},
                new Object[] {"calls.pointer.", "calls.pointer", new CallPointerSettings()},
                new Object[] {"calls.code.", "calls.code", new CallCodeSettings()},
                new Object[] {"calls.notes.", "calls.notes", new CallRoomNotesSettings()},
                new Object[] {"calls.wall.", "calls.wall", new CallWallSettings()},
                new Object[] {"calls.video.", "calls.video", new CallVideoSettings()},
                new Object[] {"calls.relay.video-per-second", "calls.relay", new CallVideoRate()});
    }

    private static void inCallTools() throws IOException {
        for (Object[] setting : inCallToolsSettings()) {
            Map<String, String> keys = documented((String) setting[0], false);
            assertFalse(keys.isEmpty(), "application.properties documents " + setting[0]);
            bindStrictly(keys, (String) setting[1], setting[2]);
        }
    }

    @Test
    void theInCallToolsDocumentTheirDefaultsAndShipOff() throws Exception {
        for (Object[] setting : inCallToolsSettings()) {
            Object fresh = setting[2].getClass().getDeclaredConstructor().newInstance();
            assertEquals(json(fresh), json(bindStrictly(documented((String) setting[0], false), (String) setting[1], setting[2])),
                    (String) setting[0]);
        }
        assertFalse(new CallCaptionsSettings().isEnabled());
        assertFalse(new CallRoomNotesSettings().isEnabled());
        assertFalse(new CallVideoSettings().isEnabled());
        assertFalse(new CallWallSettings().isCountsAsSupervision());
    }

    @Test
    void aMisspeltKeyIsCaughtNotIgnored() {
        Map<String, String> drifted = Map.of("calls.display.pairing.enabled", "true");

        assertThrows(BindException.class, () -> bindStrictly(drifted, "calls", new CallsProperties()));
    }

    @Test
    void theDocumentedValuesAreTheFieldDefaults() throws IOException {
        CallsProperties bound = bindStrictly(documented("calls.", false), "calls", new CallsProperties());
        CallPolicySettings policy = bindStrictly(documented("calls.policy.", true), "calls.policy", new CallPolicySettings());

        assertEquals(json(new CallsProperties()), json(bound));
        assertEquals(json(new CallPolicySettings()), json(policy));
        assertEquals(json(new CallAgendaProperties()),
                json(bindStrictly(documented("calls.agenda.", false), "calls.agenda", new CallAgendaProperties())));
    }

    @Test
    void theDefaultsAreTheSafeOnes() {
        CallsProperties defaults = new CallsProperties();

        assertEquals(CallsProperties.MESH, defaults.getMedia());
        assertEquals(CallsProperties.Display.Consent.ASK_FIRST, defaults.getDisplay().getConsent());
        assertFalse(defaults.getDisplay().isPairingEnabled());
        assertEquals(12, defaults.getDisplay().getClaimHours());
        assertEquals(4, defaults.getDisplay().getMaxShown());
        assertEquals(5, defaults.getFeed().getMinPollSeconds());
        assertEquals(2, defaults.getDisplays().getPassPollSeconds());
        assertEquals("America/Los_Angeles", defaults.schoolZone().getId());
    }

    @Configuration
    @EnableConfigurationProperties(CallsProperties.class)
    static class Bound {
    }

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(Bound.class);

    @Test
    void aPairingLongerThanTwelveHoursIsRefusedAtStartUp() {
        context.withPropertyValues("calls.display.claim-hours=13").run(started -> assertThat(started).hasFailed());
        context.withPropertyValues("calls.display.claim-hours=12")
                .run(started -> assertThat(started).hasNotFailed());
    }
}
