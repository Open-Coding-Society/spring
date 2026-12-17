package com.open.spring.mvc.calls.broadcast;

import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/**
 * The broadcast switches the pages read from GET /api/calls/settings (and a TV from its feed): the
 * Calls home card and the console read broadcasts.enabled, the station panel broadcasts.station-enabled
 * and, for its counters and its minutes, broadcasts.title-length, broadcasts.card-length and
 * broadcasts.station-max-minutes (Numbers, which only members get).
 */
@Configuration
public class CallBroadcastFeatures {

    /** One switch, read when a page asks, so a changed setting shows on the next answer. */
    public record Feature(String key, Supplier<Object> read) implements CallFeatureSetting {
        @Override
        public Object value() {
            return read.get();
        }
    }

    @Bean
    public CallFeatureSetting broadcastsEnabled(CallBroadcastSettings settings) {
        return new Feature("broadcasts.enabled", settings::isEnabled);
    }

    @Bean
    public CallFeatureSetting broadcastsStationEnabled(CallBroadcastSettings settings) {
        return new Feature("broadcasts.station-enabled", () -> settings.isEnabled() && settings.isStationEnabled());
    }

    @Bean
    public CallFeatureSetting broadcastsTitleLength(CallBroadcastSettings settings) {
        return new Feature("broadcasts.title-length", settings::getTitleLength);
    }

    @Bean
    public CallFeatureSetting broadcastsCardLength(CallBroadcastSettings settings) {
        return new Feature("broadcasts.card-length", settings::getCardLength);
    }

    @Bean
    public CallFeatureSetting broadcastsStationMaxMinutes(CallBroadcastSettings settings) {
        return new Feature("broadcasts.station-max-minutes", settings::getStationMaxMinutes);
    }
}
