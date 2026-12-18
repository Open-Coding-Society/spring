package com.open.spring.mvc.github;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * calls.github.* : how OCS reads GitHub (docs/github.md). Where GitHub's API is and the school's token are
 * github.api.base-url and github.api.token, the values AI grading already reads (GitHubApi). Every default is
 * in a field initializer; application.properties's calls.* keys bind to CallsProperties, so these stay out of it.
 */
@Component
@ConfigurationProperties(prefix = "calls.github")
@Validated
@Data
public class GitHubProperties {

    /** Off: every GitHub read answers 404 GITHUB_OFF and the pages hide what GitHub would fill. */
    private boolean enabled = true;

    /** Minutes an answer is used before GitHub is asked again (with its ETag, so an unchanged answer is a 304). */
    @Min(1)
    @Max(240)
    private int cacheMinutes = 10;

    /** Hours an answer that can't change (a commit or a file at a whole sha) is kept. */
    @Min(1)
    @Max(168)
    private int immutableHours = 24;

    /** The most answers kept in memory; the least recently used goes first. */
    @Min(10)
    @Max(100000)
    private int cacheEntries = 2000;

    /** The biggest answer read from GitHub, in KB; a bigger one is 502 GITHUB_TOO_LARGE. */
    @Min(16)
    @Max(16384)
    private int maxAnswerKb = 1024;

    /** Without a token: GitHub requests the whole server may make in any hour (GitHub allows 60). */
    @Min(1)
    @Max(60)
    private int perHourWithoutToken = 50;

    /** A person's read stops when GitHub says this many requests are left this hour. */
    @Min(0)
    @Max(5000)
    private int floor = 5;

    /** A read nobody asked for (a live ship moment) stops when this many are left, keeping the rest for people. */
    @Min(0)
    @Max(5000)
    private int backgroundFloor = 300;

    /** Whether reads nobody asked for may run without a token. Off: they would use up the 50 an hour. */
    private boolean backgroundWithoutToken = false;
}
