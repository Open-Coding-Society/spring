package com.open.spring.mvc.calls.code;

import java.time.Duration;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.security.CallRateLimits;
import com.open.spring.mvc.calls.sharing.CallSeats;
import com.open.spring.mvc.github.GitHubException;
import com.open.spring.mvc.github.GitHubReader;
import com.open.spring.mvc.person.Person;

/**
 * Who may ask GitHub for a call's code (Code by link, the walkthrough): someone in that call, while GitHub reads
 * are on, at most calls.github.person-per-minute reads a minute each (429 SLOW_DOWN with Retry-After past it).
 * The reads themselves share github-kit's one budget and cache. GitHub's reader is outside the calls packages, so it
 * comes through an ObjectProvider (as BoardCallRule's team map does): the calls beans boot without it, and every
 * read is then GITHUB_OFF.
 */
@Component
public class CallGitHubShares {

    private final CallSeats seats;
    private final CallRateLimits limits;
    private final CallGitHubShareSettings settings;
    private final ObjectProvider<GitHubReader> readers;

    public CallGitHubShares(CallSeats seats, CallRateLimits limits, CallGitHubShareSettings settings,
            ObjectProvider<GitHubReader> readers) {
        this.seats = seats;
        this.limits = limits;
        this.settings = settings;
        this.readers = readers;
    }

    /** Whether GitHub reads are on: a reader is wired and its switch is on. */
    public boolean on() {
        GitHubReader reader = readers.getIfAvailable();
        return reader != null && reader.on();
    }

    /** GitHub's reader for a read admit() allowed: 404 GITHUB_OFF when there is none or it is off. */
    GitHubReader reader() {
        GitHubReader reader = readers.getIfAvailable();
        if (reader == null || !reader.on()) {
            throw new GitHubException(GitHubException.Code.OFF);
        }
        return reader;
    }

    /** The person's seat in the call, once they may ask: 403 NOT_IN_CALL, 404 GITHUB_OFF, 429 SLOW_DOWN. */
    public CallSeats.Seat admit(Person person, long callId) {
        CallSeats.Seat seat = seats.of(person, callId).requireInCall();
        reader();
        int perMinute = Math.max(1, settings.getPersonPerMinute());
        Duration wait = limits.take("github-person|" + person.getUid(), Duration.ofMillis(60_000L / perMinute), perMinute);
        if (!wait.isZero()) {
            throw new CallException(HttpStatus.TOO_MANY_REQUESTS, "SLOW_DOWN", CallRateLimits.retryAfterSeconds(wait));
        }
        return seat;
    }
}
