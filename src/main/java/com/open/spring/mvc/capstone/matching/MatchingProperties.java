package com.open.spring.mvc.capstone.matching;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/** matching.* : how many teams one mentor may take on match night, and how long a ranking may be (docs/match-night.md). */
@Component
@ConfigurationProperties(prefix = "matching")
@Validated
@Data
public class MatchingProperties {

    /** Teams one mentor may be matched with. */
    @Min(1)
    @Max(10)
    private int mentorCapacity = 2;

    /** The most entries one ranking may have. */
    @Min(1)
    @Max(50)
    private int maxRanked = 10;
}
