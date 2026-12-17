package com.open.spring.mvc.calls.wall;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/** wall.max-rooms for the wall page (GET /api/calls/settings). */
@Configuration
public class CallWallFeatures {

    record Setting(String key, java.util.function.Supplier<Object> read) implements CallFeatureSetting {
        @Override
        public Object value() {
            return read.get();
        }
    }

    public static CallFeatureSetting maxRooms(CallWallSettings wall) {
        return new Setting("wall.max-rooms", wall::getMaxRooms);
    }

    @Bean
    CallFeatureSetting wallMaxRooms(CallWallSettings wall) {
        return maxRooms(wall);
    }
}
