package com.open.spring.mvc.calls.helpline;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * calls.mentors.* : how long a mentor's help line visit lets them into a team's call, and how many visits
 * one mentor may have open at once (docs/help-line.md). Kept out of application.properties, whose calls.*
 * keys all bind to CallsProperties (CallsPropertiesBinderTest); set them as environment overrides.
 */
@Component
@ConfigurationProperties(prefix = "calls.mentors")
@Validated
@Data
public class HelpLineProperties {

    /** Minutes a visit stays open after a mentor presses Visit. */
    @Min(1)
    @Max(120)
    private int visitMinutes = 20;

    /** Visits one mentor may have open at the same time. */
    @Min(1)
    @Max(5)
    private int maxVisits = 1;
}
