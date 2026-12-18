package com.open.spring.mvc.github;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import com.open.spring.mvc.calls.ManualCallScheduler;

/** GitHub's answers kept in memory: fresh for minutes, things that never change for hours, the oldest dropped first. */
class GitHubCacheTest {

    private final ManualCallScheduler.TestClock clock = new ManualCallScheduler().clock;
    private final GitHubProperties properties = new GitHubProperties();

    @Test
    void anAnswerIsFreshForCacheMinutesThenKeptForItsETag() {
        GitHubCache cache = new GitHubCache(properties, clock);
        cache.put("/repos/a/b", "\"etag-1\"", "answer", false, 100);

        assertTrue(cache.fresh("/repos/a/b").isPresent());
        clock.advance(Duration.ofMinutes(10));
        assertTrue(cache.fresh("/repos/a/b").isEmpty(), "ten minutes on, GitHub is asked again");
        assertEquals("\"etag-1\"", cache.any("/repos/a/b").orElseThrow().etag(), "with the ETag it sent");

        cache.confirm("/repos/a/b");
        assertTrue(cache.fresh("/repos/a/b").isPresent(), "a 304 makes the copy fresh again");
        assertEquals(clock.instant(), cache.any("/repos/a/b").orElseThrow().asOf());
    }

    @Test
    void whatNeverChangesIsKeptForImmutableHours() {
        GitHubCache cache = new GitHubCache(properties, clock);
        cache.put("/repos/a/b/commits/0123456789abcdef0123456789abcdef01234567", null, "commit", true, 100);

        clock.advance(Duration.ofHours(23));
        assertTrue(cache.fresh("/repos/a/b/commits/0123456789abcdef0123456789abcdef01234567").isPresent());
        clock.advance(Duration.ofHours(2));
        assertTrue(cache.fresh("/repos/a/b/commits/0123456789abcdef0123456789abcdef01234567").isEmpty());
    }

    @Test
    void theLeastRecentlyUsedAnswerGoesFirstPastCacheEntries() {
        properties.setCacheEntries(10);
        GitHubCache cache = new GitHubCache(properties, clock);
        for (int i = 0; i < 10; i++) {
            cache.put("/k" + i, null, "v" + i, false, 10);
        }
        cache.fresh("/k0");
        cache.put("/k10", null, "v10", false, 10);

        assertEquals(10, cache.size());
        assertTrue(cache.any("/k0").isPresent(), "read a moment ago");
        assertFalse(cache.any("/k1").isPresent(), "the least recently used");
    }

    @Test
    void theCacheNeverHoldsMoreThanItsByteCeiling() {
        GitHubCache cache = new GitHubCache(properties, clock);
        int big = GitHubCache.MAX_BYTES / 3;
        cache.put("/a", null, "a", false, big);
        cache.put("/b", null, "b", false, big);
        cache.put("/c", null, "c", false, big);
        cache.put("/d", null, "d", false, big);

        assertTrue(cache.bytes() <= GitHubCache.MAX_BYTES);
        assertFalse(cache.any("/a").isPresent());
        assertTrue(cache.any("/d").isPresent());
    }

    @Test
    void anAnswerGitHubNoLongerHasIsForgotten() {
        GitHubCache cache = new GitHubCache(properties, clock);
        cache.put("/repos/a/b", "\"e\"", "answer", false, 10);
        cache.forget("/repos/a/b");
        assertTrue(cache.any("/repos/a/b").isEmpty());
        assertEquals(0, cache.bytes());
    }
}
