package com.open.spring.mvc.calls.events;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/** The event room settings a page reads from GET /api/calls/settings (the Boolean also from /settings/public). */
@Configuration
public class CallEventsSettings {

    @Bean
    public CallFeatureSetting eventsEnforceWindows(CallEventsProperties events) {
        return setting("events.enforce-windows", events::isEnforceWindows);
    }

    @Bean
    public CallFeatureSetting eventsWindowLeadMinutes(CallEventsProperties events) {
        return setting("events.window-lead-minutes", events::getWindowLeadMinutes);
    }

    private static CallFeatureSetting setting(String key, java.util.function.Supplier<Object> value) {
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
