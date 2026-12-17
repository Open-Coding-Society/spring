package com.open.spring.mvc.calls.guests;

import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/**
 * The guest settings a call page reads from GET /api/calls/settings. The two switches are Booleans, so the
 * signed-out guest and watch pages also see them in GET /api/calls/settings/public.
 */
@Configuration
public class CallGuestSettings {

    @Bean
    public CallFeatureSetting guestsSpeakersEnabled(CallGuestProperties guests) {
        return setting("guests.speakers-enabled", guests::isSpeakersEnabled);
    }

    @Bean
    public CallFeatureSetting guestsWatchEnabled(CallGuestProperties guests) {
        return setting("guests.watch-enabled", guests::isWatchEnabled);
    }

    @Bean
    public CallFeatureSetting guestsMaxInviteMinutes(CallGuestProperties guests) {
        return setting("guests.max-invite-minutes", guests::getMaxInviteMinutes);
    }

    @Bean
    public CallFeatureSetting guestsMaxPerRoom(CallGuestProperties guests) {
        return setting("guests.max-per-room", guests::getMaxPerRoom);
    }

    @Bean
    public CallFeatureSetting guestsCodeHours(CallGuestProperties guests) {
        return setting("guests.code-hours", guests::getCodeHours);
    }

    static CallFeatureSetting setting(String key, Supplier<Object> value) {
        return new CallFeatureSetting() {
            @Override
            public String key() {
                return key;
            }

            @Override
            public Object value() {
                return value.get();
            }
        };
    }
}
