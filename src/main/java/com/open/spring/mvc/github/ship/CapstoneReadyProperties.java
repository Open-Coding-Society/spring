package com.open.spring.mvc.github.ship;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/** capstone.ready.* : what "ready for Night at the Museum" asks of a team's repo (GitHubReadyChecklist). */
@Component
@ConfigurationProperties(prefix = "capstone.ready")
@Validated
@Data
public class CapstoneReadyProperties {

    /** A repo pushed to within this many days counts as worked on. */
    @Min(1)
    @Max(60)
    private int staleDays = 7;

    /** A pull request open longer than this many days should be merged or closed first. */
    @Min(1)
    @Max(90)
    private int prDays = 14;
}
