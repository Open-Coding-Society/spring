package com.open.spring.mvc.calls.stage;

import java.util.List;
import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/**
 * The stage's settings as call pages read them (GET /api/calls/settings): stage.slot-seconds and
 * stage.max-lineup for the lineup panel, and stage.feedback-guests, true when the feedback QR is for
 * guests (calls.stage.feedback-audience=GUESTS), which the panel and the room TV both need. The signed-out
 * list (GET /api/calls/settings/public) carries only the switch, as it carries only Booleans.
 */
@Configuration
public class CallStageSettings {

    /** One setting, read from the bound properties each time a page asks. */
    record Setting(String key, Supplier<Object> read) implements CallFeatureSetting {
        @Override
        public Object value() {
            return read.get();
        }
    }

    /** The three settings over these properties; tests add them with CallTestStore.with. */
    public static List<CallFeatureSetting> of(CallStageProperties stage) {
        return List.of(
                new Setting("stage.slot-seconds", stage::getSlotSeconds),
                new Setting("stage.max-lineup", stage::getMaxLineup),
                new Setting("stage.feedback-guests",
                        () -> stage.getFeedbackAudience() == CallStageProperties.FeedbackAudience.GUESTS));
    }

    @Bean
    CallFeatureSetting stageSlotSeconds(CallStageProperties stage) {
        return of(stage).get(0);
    }

    @Bean
    CallFeatureSetting stageMaxLineup(CallStageProperties stage) {
        return of(stage).get(1);
    }

    @Bean
    CallFeatureSetting stageFeedbackGuests(CallStageProperties stage) {
        return of(stage).get(2);
    }
}
