package com.open.spring.mvc.calls.captions;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/** captions.enabled for the call pages (GET /api/calls/settings and /settings/public). Never the bot's key. */
@Configuration
public class CallCaptionsFeatures {

    record Setting(String key, java.util.function.Supplier<Object> read) implements CallFeatureSetting {
        @Override
        public Object value() {
            return read.get();
        }
    }

    public static CallFeatureSetting enabled(CallCaptionsSettings captions) {
        return new Setting("captions.enabled", captions::isEnabled);
    }

    @Bean
    CallFeatureSetting captionsEnabled(CallCaptionsSettings captions) {
        return enabled(captions);
    }
}
