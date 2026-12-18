package com.open.spring.mvc.github.brief;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

/**
 * calls.github.* for the GitHub loop (docs/github-loop.md): how far back a brief reaches, when an open pull request
 * counts as waiting, the label that asks a mentor for a review, and how often the mentor lounge refreshes its radar.
 * GitHubProperties binds the same prefix for the reader; each class takes only its own keys. Every default is in a
 * field initializer, so application.properties needs no line for these.
 */
@Component
@ConfigurationProperties(prefix = "calls.github")
@Validated
@Data
public class GitHubBriefProperties {

    /** The longest a brief reaches back, in days; an earlier since is moved up to this. */
    @Min(1)
    @Max(90)
    private int briefMaxDays = 30;

    /** Days a pull request stays open before the brief lists it as waiting for review. */
    @Min(0)
    @Max(60)
    private int reviewDays = 3;

    /** The label a team puts on a pull request to ask its mentor for a review (the lounge's Waiting on you). */
    @Pattern(regexp = "[^,\\s][^,]{0,49}")
    private String reviewLabel = "mentor-review";

    /** Minutes between the lounge's radar refreshes, which are background reads. */
    @Min(1)
    @Max(240)
    private int radarMinutes = 10;
}
