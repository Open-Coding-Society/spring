package com.open.spring.mvc.calls.stage;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * The calls.stage.* settings: a slot's length when the teacher doesn't pick one, how many slots a lineup
 * holds, and who the QR the room TV shows after each slot is for. Every default is in its field, so a key
 * missing from application.properties changes nothing (CallStagePropertiesTest binds the documented keys).
 */
@Component
@ConfigurationProperties(prefix = "calls.stage")
@Validated
@Data
public class CallStageProperties {

    /** Who scans the feedback QR after a slot (Mort's question 3). */
    public enum FeedbackAudience {
        /** Signed-in students, who post on the presenter's page. */
        SIGNED_IN,
        /** Anyone with a phone, through /review on the event's page; needs a teacher to open the Guest Window. */
        GUESTS
    }

    /** A slot's length when the lineup gives no minutes, in seconds (a whole number of minutes). */
    @Min(60)
    @Max(3600)
    private int slotSeconds = 300;

    /** The most slots one lineup holds; a longer one is refused with LINEUP_TOO_LONG. */
    @Min(1)
    @Max(100)
    private int maxLineup = 40;

    /** SIGNED_IN until Mort answers question 3. */
    private FeedbackAudience feedbackAudience = FeedbackAudience.SIGNED_IN;

    /** The slot length the lineup panel starts a new entry with, in whole minutes. */
    public int defaultMinutes() {
        return Math.max(1, slotSeconds / 60);
    }
}
