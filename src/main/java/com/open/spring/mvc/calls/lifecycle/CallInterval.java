package com.open.spring.mvc.calls.lifecycle;

import java.time.Instant;

/** One stretch of a person's time in a call, from its attendance row. */
public record CallInterval(Instant joinedAt, Instant leftAt) {
}
