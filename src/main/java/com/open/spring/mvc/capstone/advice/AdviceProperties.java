package com.open.spring.mvc.capstone.advice;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import lombok.ToString;

/**
 * calls.advice.* : how advice receipts read GitHub (docs/advice-receipts.md). Without a token GitHub allows the
 * whole server 60 requests an hour, so refreshes stop at github-per-hour and each repo is read at most once per
 * cache-minutes. Kept out of application.properties, whose calls.* keys all bind to CallsProperties.
 */
@Component
@ConfigurationProperties(prefix = "calls.advice")
@Validated
@Data
public class AdviceProperties {

    /**
     * Where commits are read: GitHub's API, or a stub on this machine for a test setup (http://127.0.0.1:port or
     * http://localhost:port, nothing after the port). Any other value stops Spring at startup.
     */
    @Pattern(regexp = "https://api\\.github\\.com|http://(127\\.0\\.0\\.1|localhost):[0-9]{2,5}",
            message = "must be https://api.github.com or http://127.0.0.1:<port> for a test stub")
    private String githubApi = "https://api.github.com";

    /** Held blank: a token would need a GitHub account for the server. Never logged or sent to a page. */
    @ToString.Exclude
    private String githubToken = "";

    /** Uncached GitHub requests the whole server may make in any hour. */
    @Min(1)
    @Max(5000)
    private int githubPerHour = 50;

    /** Minutes a repo's commits are kept before a refresh asks GitHub again. */
    @Min(1)
    @Max(240)
    private int cacheMinutes = 10;

    /** The latest commits one refresh reads (GitHub sends at most 100 a page). */
    @Min(1)
    @Max(100)
    private int maxCommits = 50;
}
