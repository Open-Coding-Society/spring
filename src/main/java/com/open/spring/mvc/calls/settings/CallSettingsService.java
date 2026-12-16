package com.open.spring.mvc.calls.settings;

import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.kit.CallFeatureSetting;
import com.open.spring.mvc.calls.kit.CallKit;

/**
 * What a call page may know about how calls are set up: the media, the feed's poll, and the features,
 * each by its property name after "calls." with a Boolean or Number value. The built-in ones come first
 * and a feature's CallFeatureSetting can't replace them; a value that isn't a Boolean or a Number is
 * left out, so a secret (the caption bot's key, an ingest key, a TURN credential) never gets here.
 */
@Service
public class CallSettingsService {

    private static final Logger logger = LoggerFactory.getLogger(CallSettingsService.class);

    /** GET /api/calls/settings: {media, mediaConfigured, feed: {minPollSeconds}, features}. */
    public record Settings(String media, boolean mediaConfigured, Feed feed, Map<String, Object> features) {}

    public record Feed(int minPollSeconds) {}

    /** GET /api/calls/settings/public: {media, features} with the switches only. */
    public record PublicSettings(String media, Map<String, Object> features) {}

    private final CallsProperties properties;
    private final CallKit kit;

    public CallSettingsService(CallsProperties properties, CallKit kit) {
        this.properties = properties;
        this.kit = kit;
    }

    public Settings forMembers() {
        return new Settings(properties.mediaName(), properties.isMediaConfigured(),
                new Feed(properties.getFeed().getMinPollSeconds()), features());
    }

    public PublicSettings forEveryone() {
        Map<String, Object> switches = new LinkedHashMap<>();
        features().forEach((key, value) -> {
            if (value instanceof Boolean) {
                switches.put(key, value);
            }
        });
        return new PublicSettings(properties.mediaName(), switches);
    }

    private Map<String, Object> features() {
        Map<String, Object> features = new LinkedHashMap<>();
        CallsProperties.Display display = properties.getDisplay();
        features.put("display.pairing-enabled", display.isPairingEnabled());
        features.put("display.max-shown", display.getMaxShown());
        features.put("display.claim-hours", display.getClaimHours());
        features.put("display.code-minutes", display.getCodeMinutes());
        features.put("displays.pass-poll-seconds", properties.getDisplays().getPassPollSeconds());
        features.put("mesh.max-people", properties.getMesh().getMaxPeople());
        features.put("relay.pointer-per-second", properties.getRelay().getPointerPerSecond());
        features.put("relay.code-per-second", properties.getRelay().getCodePerSecond());
        features.put("relay.hand-per-second", properties.getRelay().getHandPerSecond());
        for (CallFeatureSetting setting : kit.settings()) {
            try {
                String key = setting.key();
                Object value = setting.value();
                if (key == null || features.containsKey(key)) {
                    continue;
                }
                if (value instanceof Boolean || value instanceof Number) {
                    features.put(key, value);
                } else {
                    logger.warn("Call setting {} is left out: only a Boolean or a Number may reach the pages", key);
                }
            } catch (RuntimeException e) {
                logger.warn("A call setting could not be read: {}", e.getMessage());
            }
        }
        return features;
    }
}
