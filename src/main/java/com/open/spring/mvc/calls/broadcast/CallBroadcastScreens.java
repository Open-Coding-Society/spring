package com.open.spring.mvc.calls.broadcast;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.pairing.CallDisplayClaimEntity;
import com.open.spring.mvc.calls.pairing.CallDisplayClaimJpaRepository;
import com.open.spring.mvc.calls.pairing.CallDisplayClaimService;
import com.open.spring.mvc.calls.pairing.CallDisplayScreens;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

/**
 * The paired TVs a broadcast can go to, read from the pairing tables (CallDisplayClaimService owns
 * them; this only reads), and whether each one is polling: a TV that hasn't asked for its feed in
 * three poll intervals is offline since its last poll.
 */
@Component
public class CallBroadcastScreens {

    /** A paired screen and the call room it is paired with. */
    public record Paired(long id, String name, String roomName, String roomTitle, String contextType, String contextKey,
            String claimedBy) {}

    private final CallDisplayClaimJpaRepository table;
    private final CallDisplayClaimService claims;
    private final CallDisplayScreens statuses;
    private final CallBroadcastChannels channels;
    private final CallsProperties properties;

    public CallBroadcastScreens(CallDisplayClaimJpaRepository table, CallDisplayClaimService claims,
            CallDisplayScreens statuses, CallBroadcastChannels channels, CallsProperties properties) {
        this.table = table;
        this.claims = claims;
        this.statuses = statuses;
        this.channels = channels;
        this.properties = properties;
    }

    /** Every screen paired now, newest first; none while pairing is off. */
    public List<Paired> all(Instant now) {
        if (!properties.getDisplay().isPairingEnabled()) {
            return List.of();
        }
        List<Paired> paired = new ArrayList<>();
        for (CallDisplayClaimEntity claim : table.findByClaimedAtIsNotNullAndRevokedAtIsNullAndExpiresAtAfterOrderByClaimedAtDesc(now)) {
            paired(claim).ifPresent(paired::add);
        }
        return paired;
    }

    /** The screens this teacher paired; every screen for an admin. */
    public List<Paired> of(Person person, Instant now) {
        boolean admin = person.hasRole(CallRoles.ADMIN);
        return all(now).stream().filter(screen -> admin || person.getUid().equals(screen.claimedBy())).toList();
    }

    /** One screen, while it is paired. */
    public Optional<Paired> find(long id, Instant now) {
        if (!properties.getDisplay().isPairingEnabled()) {
            return Optional.empty();
        }
        return table.findById(id).filter(claim -> claim.isPaired(now)).flatMap(this::paired);
    }

    /** The TV's last feed poll: when, and whether it said it can't play sound. */
    public Optional<CallDisplayScreens.Status> lastPoll(long id) {
        return statuses.lastStatus(id);
    }

    /** Whether the TV asked for its feed within the last three poll intervals. */
    public boolean online(long id, Instant now) {
        return lastPoll(id).map(status -> !status.at().isBefore(now.minus(onlineWithin()))).orElse(false);
    }

    Duration onlineWithin() {
        return Duration.ofSeconds(3L * Math.max(1, properties.getFeed().getMinPollSeconds()));
    }

    public CallBroadcastChannels.Channels channelsOf(long id) {
        return channels.of(id);
    }

    public CallBroadcastChannels.Channels setChannels(long id, boolean school, List<String> courses) {
        return channels.set(id, school, courses);
    }

    private Optional<Paired> paired(CallDisplayClaimEntity claim) {
        Optional<CallRoomEntity> room = claims.roomOf(claim);
        if (room.isEmpty()) {
            return Optional.empty();
        }
        CallRoomEntity found = room.get();
        return Optional.of(new Paired(claim.getId(), claim.getName(), found.getRoomName(), found.getTitle(),
                claim.getContextType().name(), claim.getContextKey(), claim.getClaimedByUid()));
    }
}
