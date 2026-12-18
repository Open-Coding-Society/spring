package com.open.spring.mvc.github;

import java.time.Instant;

/** A read's answer and when GitHub sent or last confirmed it (an answer from the cache keeps GitHub's time). */
public record GitHubAnswer<T>(T value, Instant asOf) {
}
