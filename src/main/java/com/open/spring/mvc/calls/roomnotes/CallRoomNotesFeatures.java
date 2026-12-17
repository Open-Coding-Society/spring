package com.open.spring.mvc.calls.roomnotes;

import java.util.List;
import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/** notes.enabled, notes.max-stills, notes.still-seconds and notes.retention-days for the call pages. */
@Configuration
public class CallRoomNotesFeatures {

    record Setting(String key, Supplier<Object> read) implements CallFeatureSetting {
        @Override
        public Object value() {
            return read.get();
        }
    }

    public static List<CallFeatureSetting> of(CallRoomNotesSettings notes) {
        return List.of(new Setting("notes.enabled", notes::isEnabled),
                new Setting("notes.max-stills", notes::getMaxStills),
                new Setting("notes.still-seconds", notes::getStillSeconds),
                new Setting("notes.retention-days", notes::getRetentionDays));
    }

    @Bean
    CallFeatureSetting notesEnabled(CallRoomNotesSettings notes) {
        return of(notes).get(0);
    }

    @Bean
    CallFeatureSetting notesMaxStills(CallRoomNotesSettings notes) {
        return of(notes).get(1);
    }

    @Bean
    CallFeatureSetting notesStillSeconds(CallRoomNotesSettings notes) {
        return of(notes).get(2);
    }

    @Bean
    CallFeatureSetting notesRetentionDays(CallRoomNotesSettings notes) {
        return of(notes).get(3);
    }
}
