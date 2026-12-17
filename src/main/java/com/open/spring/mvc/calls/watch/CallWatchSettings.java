package com.open.spring.mvc.calls.watch;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/** The lap screen's settings a call page reads from GET /api/calls/settings. */
@Configuration
public class CallWatchSettings {

    @Bean
    public CallFeatureSetting watchStudentsAllowed(CallWatchProperties watch) {
        return setting("watch.students-allowed", watch::isStudentsAllowed);
    }

    @Bean
    public CallFeatureSetting watchMaxPerRoom(CallWatchProperties watch) {
        return setting("watch.max-per-room", watch::getMaxPerRoom);
    }

    static CallFeatureSetting setting(String key, java.util.function.Supplier<Object> value) {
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
