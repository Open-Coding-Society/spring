package com.open.spring.mvc.github;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Answers a GitHubException from any controller, so every GitHub feature (in this package or a calls one) gives
 * pages the same shape: the code's status and {"reason": "GITHUB_<CODE>"}, Retry-After when GitHub is busy or
 * unreachable (at least 30 seconds), and, when the reader had one, the last copy as copy with stale: true and asOf
 * (when GitHub sent it). The other refusals of this package's controllers (CallException) are CallExceptionHandler's,
 * once GitHubPackage is in its list.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GitHubExceptionHandler {

    // The shortest wait a busy or unreachable answer asks for, so pages never ask again at once.
    static final int LEAST_RETRY_SECONDS = 30;

    @ExceptionHandler(GitHubException.class)
    public ResponseEntity<Map<String, Object>> refused(GitHubException refusal) {
        HttpStatus status = refusal.getCode().status();
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status);
        if (status == HttpStatus.SERVICE_UNAVAILABLE) {
            Integer retry = refusal.getRetryAfterSeconds();
            response.header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(LEAST_RETRY_SECONDS, retry == null ? 0 : retry)));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("reason", refusal.getCode().reason());
        if (refusal.getLastCopy() != null) {
            body.put("stale", true);
            body.put("asOf", refusal.getAsOf() == null ? null : refusal.getAsOf().toString());
            body.put("copy", refusal.getLastCopy());
        }
        return response.body(body);
    }
}
