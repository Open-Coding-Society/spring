package com.open.spring.mvc.capstone.advice;

import java.time.Instant;
import java.util.List;

/** Where a refresh reads a team's latest commits: GitHub (GitHubCommitsClient), or a stand-in in tests. */
public interface AdviceGitHub {

    /** One commit as a receipt needs it; author is the GitHub login, null for a commit without an account. */
    record Commit(String sha, String url, String message, String author, Instant committedAt) {}

    /** The latest commits of a public owner/name repo, newest first. */
    List<Commit> latestCommits(String repo, int max);

    /** GitHub's own limit was reached: try again after this many seconds. */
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
}
