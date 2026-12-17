package com.open.spring.mvc.capstone.andon;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * The team pulse's settings (capstone.andon.* in application.properties): how often the teachers' pulse wall asks
 * again, and how many days of light changes the history keeps.
 */
@Component
@ConfigurationProperties(prefix = "capstone.andon")
@Validated
@Data
public class AndonProperties {

    /** Seconds between the pulse wall's reads; GET /api/andon hands it to the page as refreshSeconds. */
    @Min(5)
    @Max(300)
    private int wallRefreshSeconds = 15;

    /** Days a light change stays in capstone_andon; older rows go on the next change. */
    @Min(1)
    @Max(3650)
    private int historyDays = 120;
}
