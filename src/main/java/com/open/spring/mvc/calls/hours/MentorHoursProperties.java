package com.open.spring.mvc.calls.hours;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * mentor-hours.* : the fewest minutes a mentor must have been in a call while a teacher was connected
 * too for the call to become a pending hour (docs/mentor-hours.md). Shorter stretches are not written.
 */
@Component
@ConfigurationProperties(prefix = "mentor-hours")
@Validated
@Data
public class MentorHoursProperties {

    /** The fewest supervised minutes that make a pending hour. */
    @Min(1)
    @Max(240)
    private int minMinutes = 5;
}
