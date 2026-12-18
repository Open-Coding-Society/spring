package com.open.spring.mvc.calls.code;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Pair mode (calls.pair.*). */
@Component
@ConfigurationProperties(prefix = "calls.pair")
public class CallPairSettings {

    /** One driver's turn, in minutes. */
    private int minutes = 7;

    public int getMinutes() {
        return minutes;
    }

    public void setMinutes(int minutes) {
        this.minutes = minutes;
    }
}
