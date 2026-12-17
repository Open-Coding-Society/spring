package com.open.spring.mvc.calls.pairing;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * What Spring remembers about paired TVs between requests, in memory only: each screen's last status
 * from its feed (for the teacher's list), and which pass identity belongs to which screen (so the pass
 * guard knows a TV's pass when it arrives in a call). A restart forgets both; a TV asks again within
 * seconds. The night's clean-up keeps only the screens still paired.
 */
@Component
public class CallDisplayScreens {

    /** What a TV said in its last feed poll: showing, starting or idle, whether sound is blocked, its page's version. */
    public record Status(String status, boolean soundBlocked, String version, Instant at) {}

    private final Map<Long, Status> statuses = new HashMap<>();
    private final Map<String, Long> screensByIdentity = new HashMap<>();

    public synchronized void record(long screenId, Status status) {
        statuses.put(screenId, status);
    }

    public synchronized Optional<Status> lastStatus(long screenId) {
        return Optional.ofNullable(statuses.get(screenId));
    }

    /** This identity's pass was handed to this screen. */
    public synchronized void remember(String identity, long screenId) {
        screensByIdentity.put(identity, screenId);
    }

    /** The screen this pass identity was handed to, if it was one of the paired screens'. */
    public synchronized OptionalLong screenOf(String identity) {
        Long screenId = screensByIdentity.get(identity);
        return screenId == null ? OptionalLong.empty() : OptionalLong.of(screenId);
    }

    /**
     * An unpaired screen's status goes. Its identity stays known, so a pass it still holds is refused
     * when it arrives, until the night's clean-up.
     */
    public synchronized void forgetStatus(long screenId) {
        statuses.remove(screenId);
    }

    /** Keeps only these screens; returns the identities forgotten, for the call presence to forget too. */
    public synchronized List<String> keepOnly(Set<Long> screenIds) {
        statuses.keySet().retainAll(screenIds);
        List<String> forgotten = new ArrayList<>();
        screensByIdentity.entrySet().removeIf(entry -> {
            boolean gone = !screenIds.contains(entry.getValue());
            if (gone) {
                forgotten.add(entry.getKey());
            }
            return gone;
        });
        return forgotten;
    }
}
