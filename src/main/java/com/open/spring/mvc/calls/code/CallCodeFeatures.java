package com.open.spring.mvc.calls.code;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/** code.max-bytes for the Share code box (GET /api/calls/settings). */
@Configuration
public class CallCodeFeatures {

    record Setting(String key, java.util.function.Supplier<Object> read) implements CallFeatureSetting {
        @Override
        public Object value() {
            return read.get();
        }
    }

    public static CallFeatureSetting maxBytes(CallCodeSettings code) {
        return new Setting("code.max-bytes", code::getMaxBytes);
    }

    @Bean
    CallFeatureSetting codeMaxBytes(CallCodeSettings code) {
        return maxBytes(code);
    }
}
