package com.open.spring.mvc.calls.code;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** The pull request walkthrough (calls.walk.*): how often the presenter's position may move. */
@Component
@ConfigurationProperties(prefix = "calls.walk")
public class CallWalkSettings {

    /** PUT /api/calls/{id}/walk at most once per this many milliseconds in the long run (two may come at once). */
    private int minIntervalMs = 300;

    public int getMinIntervalMs() {
        return minIntervalMs;
    }

    public void setMinIntervalMs(int minIntervalMs) {
        this.minIntervalMs = minIntervalMs;
    }
}
