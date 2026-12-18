package com.open.spring.mvc.github.ship;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * calls.github.* for the showcase (docs/github-showcase.md): how often a team's live call is checked for ship
 * moments, how many calls at once, how long a moment shows, and how much history the timelapse reads. The
 * reader's own calls.github.* settings are GitHubProperties'; both bind the same prefix, each its own keys,
 * and neither belongs in application.properties (its calls.* keys bind to CallsProperties).
 */
@Component
@ConfigurationProperties(prefix = "calls.github")
@Validated
@Data
public class GitHubShowcaseProperties {

    /** Seconds between two looks at a team's repo while its call is live. Each look is one BACKGROUND read or three. */
    @Min(5)
    @Max(600)
    private int watchSeconds = 60;

    /** The most calls watched at once; past it, the newest calls are watched and the oldest let go. */
    @Min(1)
    @Max(50)
    private int watchCalls = 10;

    /** Seconds a ship moment's banner stays on laptops and on the team's TV before it leaves. */
    @Min(2)
    @Max(30)
    private int shipHoldSeconds = 6;

    /** Seconds a team's row on the classroom TV says SHIPPED after a merge in its call. */
    @Min(10)
    @Max(600)
    private int shipRowSeconds = 60;

    /** The most pages of 100 commits the timelapse reads for one team. */
    @Min(1)
    @Max(30)
    private int timelapsePages = 10;

    /** Hours a team's timelapse is kept before GitHub is asked again. */
    @Min(1)
    @Max(48)
    private int timelapseHours = 6;
}
