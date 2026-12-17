package com.open.spring.mvc.calls.video;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Data;

/**
 * calls.relay.video-per-second, beside the relay's pointer, code and hand rates: how many remote presses
 * one person may send a second (2). CallVideoSettings reads it through here.
 */
@Data
@Component
@ConfigurationProperties(prefix = "calls.relay")
public class CallVideoRate {

    private int videoPerSecond = 2;
}
