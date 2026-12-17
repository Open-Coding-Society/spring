package com.open.spring.mvc.calls.quiz;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * The quiz settings (calls.quiz.*): how often a phone asks for the quiz, and the limits on a set. The
 * defaults live here, not in application.properties.
 */
@Component
@ConfigurationProperties(prefix = "calls.quiz")
public class CallQuizProperties {

    private int pollMs = 1500;
    private int maxQuestions = 30;
    private int maxSeconds = 120;

    /** How often a phone asks for the quiz (it waits longer while the server is busy). */
    public int getPollMs() {
        return pollMs;
    }

    public void setPollMs(int pollMs) {
        this.pollMs = Math.max(500, pollMs);
    }

    public int getMaxQuestions() {
        return maxQuestions;
    }

    public void setMaxQuestions(int maxQuestions) {
        this.maxQuestions = Math.max(1, maxQuestions);
    }

    /** The longest a question may stay open. */
    public int getMaxSeconds() {
        return maxSeconds;
    }

    public void setMaxSeconds(int maxSeconds) {
        this.maxSeconds = Math.max(5, maxSeconds);
    }
}
