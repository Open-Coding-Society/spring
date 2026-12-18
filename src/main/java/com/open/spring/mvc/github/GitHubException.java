package com.open.spring.mvc.github;

import java.time.Instant;
import java.util.function.Function;

import org.springframework.http.HttpStatus;

/**
 * A GitHub read that didn't give an answer, by code. GitHubExceptionHandler answers it with the code's status
 * and {"reason": "GITHUB_<CODE>"}, a Retry-After when the code has one, and the last copy the reader had (with
 * stale: true and asOf) when it had one. The message is the reason alone, so neither a link a person typed nor
 * anything about the server's token reaches a log line through it.
 */
public class GitHubException extends RuntimeException {

    public enum Code {
        /** The team hasn't set its repo (on the team room's Repo tab). */
        NO_REPO(HttpStatus.NOT_FOUND),
        /** The repo is private; OCS reads public repos only, even when the server's token could read it. */
        REPO_PRIVATE(HttpStatus.FORBIDDEN),
        /** GitHub has no such repo, file, pull request or ref (or a moved repo, whose redirect isn't followed). */
        NOT_FOUND(HttpStatus.NOT_FOUND),
        /** The hour's requests are used up: GitHub's limit or the server's own count. Retry-After says when. */
        BUSY(HttpStatus.SERVICE_UNAVAILABLE),
        /** GitHub didn't answer, or answered with an error of its own. */
        UNREACHABLE(HttpStatus.SERVICE_UNAVAILABLE),
        /** A link a person gave isn't one GitHubLinkRules reads. */
        LINK_NOT_ALLOWED(HttpStatus.BAD_REQUEST),
        /** GitHub's answer was bigger than calls.github.max-answer-kb. */
        TOO_LARGE(HttpStatus.BAD_GATEWAY),
        /** calls.github.enabled is false. */
        OFF(HttpStatus.NOT_FOUND);

        private final HttpStatus status;

        Code(HttpStatus status) {
            this.status = status;
        }

        public HttpStatus status() {
            return status;
        }

        /** The reason a page reads: GITHUB_ and the code. */
        public String reason() {
            return "GITHUB_" + name();
        }
    }

    private final Code code;
    private final Integer retryAfterSeconds;
    private final transient Object lastCopy;
    private final Instant asOf;

    public GitHubException(Code code) {
        this(code, null, null, null);
    }

    public GitHubException(Code code, Integer retryAfterSeconds) {
        this(code, retryAfterSeconds, null, null);
    }

    private GitHubException(Code code, Integer retryAfterSeconds, Object lastCopy, Instant asOf) {
        super(code.reason());
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
        this.lastCopy = lastCopy;
        this.asOf = asOf;
    }

    /** The same refusal carrying the last copy the reader had of what was asked, and when GitHub sent it. */
    public GitHubException withLastCopy(Object copy, Instant copiedAt) {
        return copy == null ? this : new GitHubException(code, retryAfterSeconds, copy, copiedAt);
    }

    /**
     * The same refusal with its last copy turned into what the route answers, so a page can keep showing it
     * (GitHubExceptionHandler sends it as copy). Without a copy it is this refusal.
     */
    public GitHubException mapLastCopy(Function<Object, Object> view) {
        return lastCopy == null ? this : new GitHubException(code, retryAfterSeconds, view.apply(lastCopy), asOf);
    }

    public Code getCode() {
        return code;
    }

    /** Seconds to wait, for BUSY and UNREACHABLE; null for the others. */
    public Integer getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    /** What the reader last read for this request (a typed answer), or null. */
    public Object getLastCopy() {
        return lastCopy;
    }

    /** When the last copy came from GitHub, or null with no copy. */
    public Instant getAsOf() {
        return asOf;
    }
}
