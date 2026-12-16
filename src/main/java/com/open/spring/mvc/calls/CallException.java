package com.open.spring.mvc.calls;

import org.springframework.http.HttpStatus;

import lombok.Getter;

/**
 * A refused calls request, answered by CallExceptionHandler with this status and {"reason": reason}, plus a
 * Retry-After header when retryAfterSeconds is set (a 429 says how long to wait; every 503 gets one anyway).
 */
@Getter
public class CallException extends RuntimeException {

    private final HttpStatus status;
    private final String reason;
    private final Integer retryAfterSeconds;

    public CallException(HttpStatus status, String reason) {
        this(status, reason, null);
    }

    public CallException(HttpStatus status, String reason, Integer retryAfterSeconds) {
        super(reason);
        this.status = status;
        this.reason = reason;
        this.retryAfterSeconds = retryAfterSeconds;
    }
}
