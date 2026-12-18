package com.open.spring.mvc.capstone.advice;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * calls.advice.* : advice receipts (docs/advice-receipts.md). GitHub itself is read through the server's one
 * GitHubReader, so where it is, the token, the cache and the hourly budget are github.api.* and calls.github.*
 * (docs/github.md). Kept out of application.properties, whose calls.* keys all bind to CallsProperties.
 */
@Component
@ConfigurationProperties(prefix = "calls.advice")
@Validated
@Data
public class AdviceProperties {

    /** The latest commits one refresh reads (GitHub sends at most 100 a page). */
    @Min(1)
    @Max(100)
    private int maxCommits = 50;
}
