package com.open.spring.mvc.calls.code;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Data;

/** calls.code.*: Share code, a runner's code sent to the call as text, never pixels and never run. */
@Data
@Component
@ConfigurationProperties(prefix = "calls.code")
public class CallCodeSettings {

    /** The most bytes of code (UTF-8) one snapshot may carry. */
    private int maxBytes = 16_384;
}
