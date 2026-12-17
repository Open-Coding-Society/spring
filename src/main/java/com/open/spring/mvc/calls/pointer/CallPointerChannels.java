package com.open.spring.mvc.calls.pointer;

import java.util.List;
import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.kit.CallFeatureSetting;
import com.open.spring.mvc.calls.kit.CallRelayChannel;

/**
 * The pointer's two relay channels (pointer and ink) and the settings the call pages read:
 * pointer.per-second, pointer.ink-seconds and pointer.ink-max-strokes.
 */
@Configuration
public class CallPointerChannels {

    record Setting(String key, Supplier<Object> read) implements CallFeatureSetting {
        @Override
        public Object value() {
            return read.get();
        }
    }

    /** Both channels; tests add them with CallTestStore.with. */
    public static List<CallRelayChannel> of(CallPointerService pointers, CallsProperties properties,
            CallPolicySettings policy) {
        return List.of(new CallPointerChannel("pointer", pointers, properties, policy),
                new CallPointerChannel("ink", pointers, properties, policy));
    }

    public static List<CallFeatureSetting> settings(CallPointerSettings pointer) {
        return List.of(new Setting("pointer.per-second", pointer::getPerSecond),
                new Setting("pointer.ink-seconds", pointer::getInkSeconds),
                new Setting("pointer.ink-max-strokes", pointer::getInkMaxStrokes));
    }

    @Bean
    CallRelayChannel pointerChannel(CallPointerService pointers, CallsProperties properties, CallPolicySettings policy) {
        return of(pointers, properties, policy).get(0);
    }

    @Bean
    CallRelayChannel inkChannel(CallPointerService pointers, CallsProperties properties, CallPolicySettings policy) {
        return of(pointers, properties, policy).get(1);
    }

    @Bean
    CallFeatureSetting pointerPerSecond(CallPointerSettings pointer) {
        return settings(pointer).get(0);
    }

    @Bean
    CallFeatureSetting pointerInkSeconds(CallPointerSettings pointer) {
        return settings(pointer).get(1);
    }

    @Bean
    CallFeatureSetting pointerInkMaxStrokes(CallPointerSettings pointer) {
        return settings(pointer).get(2);
    }
}
