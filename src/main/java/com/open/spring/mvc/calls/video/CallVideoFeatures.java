package com.open.spring.mvc.calls.video;

import java.util.List;
import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/**
 * What the call pages read about Play a video (GET /api/calls/settings): video.enabled and
 * video.students (Booleans, also signed out) and relay.video-per-second, the remote's rate.
 */
@Configuration
public class CallVideoFeatures {

    record Setting(String key, Supplier<Object> read) implements CallFeatureSetting {
        @Override
        public Object value() {
            return read.get();
        }
    }

    /** The three settings over these properties; tests add them with CallTestStore.with. */
    public static List<CallFeatureSetting> of(CallVideoSettings video) {
        return List.of(
                new Setting("video.enabled", video::isEnabled),
                new Setting("video.students", () -> video.isEnabled() && video.isStudents()),
                new Setting("relay.video-per-second", video::getPerSecond));
    }

    @Bean
    CallFeatureSetting videoEnabled(CallVideoSettings video) {
        return of(video).get(0);
    }

    @Bean
    CallFeatureSetting videoStudents(CallVideoSettings video) {
        return of(video).get(1);
    }

    @Bean
    CallFeatureSetting videoPerSecond(CallVideoSettings video) {
        return of(video).get(2);
    }
}
