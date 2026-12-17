package com.open.spring.mvc.calls;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

import com.open.spring.mvc.calls.broadcast.CallBroadcastApiRestController;
import com.open.spring.mvc.calls.broadcast.CallBroadcastFeedSection;
import com.open.spring.mvc.calls.broadcast.CallBroadcastService;
import com.open.spring.mvc.calls.broadcast.CallBroadcastSettings;
import com.open.spring.mvc.calls.broadcast.CallBroadcastWatchKeyRoute;
import com.open.spring.mvc.calls.kit.CallKit;
import com.open.spring.mvc.calls.security.CallKeyRoute;
import com.open.spring.mvc.calls.settings.CallSettingsService;

/**
 * Broadcasts start with every other calls bean, as Spring wires them (CallsBootTest's stand-ins), on
 * the shipped mesh setting with no Galène (cards only) and on Galène; off until calls.broadcasts.enabled.
 */
class CallBroadcastBootTest {

    private static ApplicationContextRunner calls(String... settings) {
        return new ApplicationContextRunner()
                .withUserConfiguration(CallsBootTest.CallsAndStandIns.class)
                .withPropertyValues(shippedSettings())
                .withPropertyValues(settings);
    }

    /** The calls.* and courses.* lines of application.properties as they ship (mesh, no Galène, broadcasts off). */
    private static String[] shippedSettings() {
        try {
            Properties file = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
            return file.stringPropertyNames().stream()
                    .filter(key -> key.startsWith("calls.") || key.startsWith("courses."))
                    .map(key -> key + "=" + file.getProperty(key))
                    .toArray(String[]::new);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void broadcastsStartUnderMeshWithNoGaleneAndAreOffByDefault() {
        calls().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(CallBroadcastService.class).hasSingleBean(CallBroadcastApiRestController.class);
            CallBroadcastSettings settings = context.getBean(CallBroadcastSettings.class);
            assertThat(settings.isEnabled()).isFalse();
            assertThat(settings.isStationEnabled()).isFalse();
            assertThat(settings.getMaxLive()).isEqualTo(4);
            assertThat(settings.getMaxMinutes()).isEqualTo(60);
            assertThat(settings.isIngestEnabled()).isFalse();
            assertThat(context.getBean(CallKit.class).feedSections()).anyMatch(CallBroadcastFeedSection.class::isInstance);
            assertThat(context.getBeansOfType(CallKeyRoute.class).values()).anyMatch(CallBroadcastWatchKeyRoute.class::isInstance);
            Map<String, Object> features = context.getBean(CallSettingsService.class).forEveryone().features();
            assertThat(features).containsEntry("broadcasts.enabled", false).containsEntry("broadcasts.station-enabled", false)
                    .doesNotContainKey("broadcasts.station-max-minutes");
            // Members also get the numbers the station panel counts and offers with.
            assertThat(context.getBean(CallSettingsService.class).forMembers().features())
                    .containsEntry("broadcasts.title-length", 40).containsEntry("broadcasts.card-length", 90)
                    .containsEntry("broadcasts.station-max-minutes", 10);
        });
    }

    @Test
    void broadcastsStartOnGaleneWithTheSettingsOn() {
        calls("calls.media=galene", "calls.galene.url=" + CallTestStore.GALENE_URL, "calls.galene.key=" + CallTestStore.GALENE_KEY,
                "calls.broadcasts.enabled=true", "calls.broadcasts.station-enabled=true", "calls.broadcasts.ingest-group=ocs-ingest")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(CallBroadcastSettings.class).isIngestEnabled()).isTrue();
                    Map<String, Object> features = context.getBean(CallSettingsService.class).forEveryone().features();
                    assertThat(features).containsEntry("broadcasts.enabled", true)
                            .containsEntry("broadcasts.station-enabled", true);
                });
    }
}
