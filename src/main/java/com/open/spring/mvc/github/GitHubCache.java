package com.open.spring.mvc.github;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * GitHub's answers in memory, never in the database, by the address they came from. An answer is used for
 * calls.github.cache-minutes, then kept with its ETag so GitHub can answer 304 (unchanged), and so a read that
 * fails can still show it with when it was from. An answer that can't change (a commit or a file at a whole
 * sha) is used for calls.github.immutable-hours. At most calls.github.cache-entries answers and MAX_BYTES of
 * GitHub's bodies are kept; past either, the least recently used goes first.
 */
@Component
public class GitHubCache {

    /** The most bytes of GitHub's answers kept at once, whatever cache-entries allows. */
    static final int MAX_BYTES = 64 * 1024 * 1024;

    /** One kept answer: its ETag (or null), the typed value, when GitHub last sent or confirmed it. */
    public record Entry(String etag, Object value, Instant asOf, boolean immutable, int bytes) {}

    private final GitHubProperties properties;
    private final Clock clock;
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(64, 0.75f, true);
    private long bytes;

    @Autowired
    public GitHubCache(GitHubProperties properties) {
        this(properties, Clock.systemUTC());
    }

    public GitHubCache(GitHubProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /** The answer for this address if it is still to be used as it is. */
    public synchronized Optional<Entry> fresh(String address) {
        Entry entry = entries.get(address);
        if (entry == null) {
            return Optional.empty();
        }
        Duration life = entry.immutable() ? Duration.ofHours(properties.getImmutableHours())
                : Duration.ofMinutes(properties.getCacheMinutes());
        return entry.asOf().plus(life).isAfter(clock.instant()) ? Optional.of(entry) : Optional.empty();
    }

    /** The answer for this address however old: for its ETag, or to show when GitHub can't be read. */
    public synchronized Optional<Entry> any(String address) {
        return Optional.ofNullable(entries.get(address));
    }

    /** Keeps GitHub's answer for this address. */
    public synchronized void put(String address, String etag, Object value, boolean immutable, int bodyBytes) {
        forget(address);
        Entry entry = new Entry(etag, value, clock.instant(), immutable, Math.max(0, bodyBytes));
        entries.put(address, entry);
        bytes += entry.bytes();
        Iterator<Map.Entry<String, Entry>> oldest = entries.entrySet().iterator();
        while ((entries.size() > properties.getCacheEntries() || bytes > MAX_BYTES) && oldest.hasNext()) {
            Map.Entry<String, Entry> dropped = oldest.next();
            if (dropped.getKey().equals(address) && entries.size() == 1) {
                break;
            }
            bytes -= dropped.getValue().bytes();
            oldest.remove();
        }
    }

    /** GitHub answered 304: the kept answer is current as of now. */
    public synchronized Optional<Entry> confirm(String address) {
        Entry entry = entries.get(address);
        if (entry == null) {
            return Optional.empty();
        }
        Entry confirmed = new Entry(entry.etag(), entry.value(), clock.instant(), entry.immutable(), entry.bytes());
        entries.put(address, confirmed);
        return Optional.of(confirmed);
    }

    /** GitHub no longer has it. */
    public synchronized void forget(String address) {
        Entry gone = entries.remove(address);
        if (gone != null) {
            bytes -= gone.bytes();
        }
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized long bytes() {
        return bytes;
    }
}
