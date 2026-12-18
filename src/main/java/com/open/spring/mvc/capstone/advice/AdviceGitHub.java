package com.open.spring.mvc.capstone.advice;

import java.time.Instant;
import java.util.List;

/**
 * Where a refresh reads a team's latest commits: GitHubCommitsClient, through the server's one GitHubReader (its
 * cache and hourly budget). Its refusals are advice's own, so AdviceService answers with advice's reasons.
 */
public interface AdviceGitHub {

    /** One commit as a receipt needs it; author is the GitHub login, null for a commit without an account. */
    record Commit(String sha, String url, String message, String author, Instant committedAt) {}

    /** The latest commits, and whether they are the copy kept from an earlier read (GitHub wasn't asked). */
    record Latest(List<Commit> commits, boolean cached) {}

    /** The latest commits of a public owner/name repo, newest first. */
    Latest latestCommits(String repo, int max);

    /** GitHub's own limit, or the server's hourly budget, was reached: try again after this many seconds. */
    class Limited extends RuntimeException {
        private final int retryAfterSeconds;

        public Limited(int retryAfterSeconds) {
            super("GitHub's rate limit");
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public int retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }

    /** GitHub could not be reached, or answered in a way a refresh can't use. */
    class Unreachable extends RuntimeException {
        public Unreachable(String why) {
            super(why);
        }
    }

    /** No public repo has that name. */
    class NotFound extends RuntimeException {
        public NotFound() {
            super("no such public repo");
        }
    }

    /** The school turned GitHub reads off (calls.github.enabled=false). */
    class Off extends RuntimeException {
        public Off() {
            super("GitHub reads are off");
        }
    }
}
