package com.open.spring.mvc.calls.guests;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallDecision;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallIdentity;
import com.open.spring.mvc.calls.CallMedia;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallPolicy;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRules;
import com.open.spring.mvc.calls.CallScheduler;
import com.open.spring.mvc.calls.CallSupervisor;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.GaleneTokens;
import com.open.spring.mvc.calls.MeshRelay;
import com.open.spring.mvc.calls.kit.CallJoinContext;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.lifecycle.CallLeft;
import com.open.spring.mvc.calls.security.CallKeys;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

/**
 * A guest speaker on the outside line. The guest is a supervised adult (CallRoles.GUEST, which CallPolicy
 * always supervises) with an identity of their own, never a moderator and nobody's account. They get a
 * pass only while a teacher is connected to the room (409 WAITING_FOR_SUPERVISOR otherwise, and the page
 * asks again), and the last teacher leaving sends them back to wait. Under Galène the pass is a presenter's;
 * under mesh it comes with a guest key for the six guest mesh routes (CallGuestMeshKeyRoute), kept only as
 * its hash. The invite's end, or a revoke, sends the guest out for good. The room's guests section names
 * them by their invite ("Dr. Rao (UCSD)").
 */
@Service
public class CallGuestSpeakers {

    /** The identity kind: a guest's identity is CallIdentity.ofKind(KIND, invite id, key). */
    public static final String KIND = "guest";
    static final String EXPIRED = "INVITE_EXPIRED";
    static final String PRINCIPAL = "guest:";

    /**
     * POST /api/calls/guests/join: the Galène pass (url, group, token) or, under mesh, the call's id, the
     * pass for its mesh join and the guest key for the guest mesh routes; with the guest's identity and
     * when the talk ends.
     */
    public record GuestPass(String media, String url, String group, String token, int expiresIn, boolean canModerate,
            Long callId, String key, String identity, List<Map<String, Object>> iceServers, Instant endsAt) {}

    /** A guest who has joined: their invite, room and identity, and the hash of their mesh key (or null). */
    record Session(long inviteId, long roomId, String roomName, String identity, String name, String organization,
            String label, String keyHash) {}

    private final CallGuestInvites invites;
    private final CallPresence presence;
    private final CallRules rules;
    private final CallSupervisor supervisor;
    private final CallMedia media;
    private final CallDirectory directory;
    private final CallsProperties properties;
    private final CallPolicySettings policy;
    private final CallGuestProperties guests;
    private final CallScheduler scheduler;
    private final Supplier<MeshRelay> mesh;
    private final Clock clock;
    private final Map<Long, Session> sessions = new ConcurrentHashMap<>();
    private final Map<String, Long> keys = new ConcurrentHashMap<>();
    // Each invite's guest identity, so the join rule knows whose invite a guest joins on.
    private final Map<String, Long> identities = new ConcurrentHashMap<>();
    private final Set<Long> endings = ConcurrentHashMap.newKeySet();

    @Autowired
    public CallGuestSpeakers(CallGuestInvites invites, CallPresence presence, CallRules rules, CallSupervisor supervisor,
            CallMedia media, CallDirectory directory, CallsProperties properties, CallPolicySettings policy,
            CallGuestProperties guests, CallScheduler scheduler, ObjectProvider<MeshRelay> mesh) {
        this(invites, presence, rules, supervisor, media, directory, properties, policy, guests, scheduler,
                mesh::getIfAvailable, Clock.systemUTC());
    }

    CallGuestSpeakers(CallGuestInvites invites, CallPresence presence, CallRules rules, CallSupervisor supervisor,
            CallMedia media, CallDirectory directory, CallsProperties properties, CallPolicySettings policy,
            CallGuestProperties guests, CallScheduler scheduler, Supplier<MeshRelay> mesh, Clock clock) {
        this.invites = invites;
        this.presence = presence;
        this.rules = rules;
        this.supervisor = supervisor;
        this.media = media;
        this.directory = directory;
        this.properties = properties;
        this.policy = policy;
        this.guests = guests;
        this.scheduler = scheduler;
        this.mesh = mesh;
        this.clock = clock;
    }

    /** POST /api/calls/guests/join {token}. */
    public GuestPass join(String token) {
        invites.requireOn();
        CallGuestInviteEntity invite = invites.open(token);
        if (clock.instant().isBefore(invite.getStartsAt().minus(CallGuestInvites.DOORS_OPEN))) {
            throw new CallException(HttpStatus.CONFLICT, "INVITE_EARLY");
        }
        if (!properties.isMediaConfigured()) {
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE");
        }
        CallRoomEntity room = invites.roomOf(invite);
        String roomName = room.getRoomName();
        CallParticipant guest = participant(invite);
        if (supervisor.isHeld(roomName, guest.identity())) {
            throw new CallException(HttpStatus.CONFLICT, "PAUSED");
        }
        admit(room, guest);
        media.ready(roomName);
        presence.rememberPass(guest);
        invites.used(invite);
        scheduleEnd(invite);
        int ttl = properties.getTokenTtlSeconds();
        if (properties.isMesh()) {
            String pass = relay().issuePass(roomName, guest.identity());
            String key = CallGuestKeys.token();
            remember(invite, room, guest.identity(), CallKeys.hash(key));
            return new GuestPass(CallsProperties.MESH, "mesh", String.valueOf(room.getId()), pass, ttl, false, room.getId(),
                    key, guest.identity(), properties.getMesh().iceServers(), invite.getEndsAt());
        }
        remember(invite, room, guest.identity(), null);
        CallsProperties.Galene galene = properties.getGalene();
        return new GuestPass(CallsProperties.GALENE, galene.endpoint(), galene.groupOf(roomName),
                GaleneTokens.join(properties, guest.identity(), roomName), ttl, false, room.getId(), null, guest.identity(),
                null, invite.getEndsAt());
    }

    /** DELETE /api/calls/invites/{id}: the invite ends now, and its guest leaves the call. */
    public void revoke(Person person, long inviteId) {
        CallGuestInviteEntity invite = invites.revoke(person, inviteId);
        end(invite.getId());
    }

    // ---- the guest mesh routes (CallGuestMeshRestController) ----

    /** The key filter's principal for a guest key ("guest:<invite id>"), while its invite is open. */
    public Optional<String> principalFor(String key) {
        if (key == null || key.isBlank() || !guests.isSpeakersEnabled()) {
            return Optional.empty();
        }
        Long inviteId = keys.get(CallKeys.hash(key.trim()));
        if (inviteId == null || invites.openById(inviteId).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(PRINCIPAL + inviteId);
    }

    /** POST /api/calls/guests/mesh/join: only while a teacher is connected, as the guest's own identity. */
    public MeshRelay.Joined meshJoin(String principal, String token, boolean shareOnly) {
        MeshRelay relay = relay();
        Session session = session(principal);
        CallGuestInviteEntity invite = invites.openById(session.inviteId())
                .orElseThrow(() -> new CallException(HttpStatus.UNAUTHORIZED, EXPIRED));
        CallRoomEntity room = invites.roomOf(invite);
        CallParticipant guest = participant(invite);
        if (supervisor.isHeld(session.roomName(), guest.identity())) {
            throw new CallException(HttpStatus.CONFLICT, "PAUSED");
        }
        admit(room, guest);
        presence.rememberPass(guest);
        return relay.join(session.roomName(), session.identity(), token, shareOnly);
    }

    public void meshHello(String principal, String connection) {
        Session session = meshSession(principal);
        relay().hello(session.roomName(), session.identity(), connection);
    }

    public void meshBeat(String principal, String connection) {
        Session session = meshSession(principal);
        relay().beat(session.roomName(), session.identity(), connection);
    }

    public void meshSignal(String principal, String connection, String to, Object signal, int size) {
        Session session = meshSession(principal);
        relay().signal(session.roomName(), session.identity(), connection, to, signal, size);
    }

    public void meshState(String principal, String connection, Boolean muted, String camera, String screen) {
        Session session = meshSession(principal);
        relay().state(session.roomName(), session.identity(), connection, muted, camera, screen);
    }

    public void meshLeave(String principal, String connection) {
        Session session = meshSession(principal);
        relay().leave(session.roomName(), session.identity(), connection);
    }

    /** 503 MEDIA_UNAVAILABLE unless the calls are on mesh: Galène guests talk to Galène itself. */
    public void requireMesh() {
        if (!properties.isMesh()) {
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE");
        }
    }

    // ---- the rules ----

    /**
     * CallGuestJoinRule: a guest is let in only for an open invite and only while a supervisor is connected.
     * CallPolicy already makes a guest wait with students and no teacher; this makes them wait alone too.
     */
    public Optional<CallDecision> check(CallJoinContext context) {
        CallParticipant joining = context.joining();
        if (!joining.roles().contains(CallRoles.GUEST)) {
            return Optional.empty();
        }
        Long inviteId = identities.get(joining.identity());
        if (inviteId == null || invites.openById(inviteId).isEmpty()) {
            return Optional.of(CallDecision.refused(CallDecision.Outcome.DENY, EXPIRED));
        }
        if (!CallPolicy.hasSupervisor(policy, context.present())) {
            return Optional.of(CallDecision.refused(CallDecision.Outcome.WAIT, CallSupervisor.WAITING_FOR_SUPERVISOR));
        }
        return Optional.empty();
    }

    /** The last teacher left: every guest speaker in the room goes back to the lobby and waits. */
    @EventListener
    public void someoneLeft(CallLeft left) {
        if (left.supervisorsLeft() > 0) {
            return;
        }
        String roomName = left.room().getRoomName();
        sessions.values().stream()
                .filter(session -> session.roomName().equals(roomName) && presence.isPresent(roomName, session.identity()))
                .forEach(session -> media.kick(roomName, session.identity(), CallSupervisor.WAITING_FOR_SUPERVISOR));
    }

    /** The call ended: its guests' keys are done; a guest still waiting asks again with the invite. */
    @EventListener
    public void ended(CallEnded ended) {
        String roomName = ended.room().getRoomName();
        sessions.values().removeIf(session -> {
            boolean done = session.roomName().equals(roomName);
            if (done && session.keyHash() != null) {
                keys.remove(session.keyHash());
            }
            return done;
        });
    }

    /**
     * The name a guest speaker goes by in this room ("Dr. Rao (UCSD)"), from their invite; empty for
     * anyone who isn't a guest here. A guest has no account, so this is how the call names them.
     */
    public Optional<String> labelIn(String roomName, String identity) {
        return sessions.values().stream()
                .filter(session -> session.roomName().equals(roomName) && session.identity().equals(identity))
                .map(Session::label)
                .findFirst();
    }

    /** The guests in the room or waiting paused, by identity: {name, organization, label}. */
    public Map<String, Object> namesIn(String roomName) {
        Set<String> held = new HashSet<>();
        supervisor.held(roomName).forEach(participant -> held.add(participant.identity()));
        Map<String, Object> names = new LinkedHashMap<>();
        sessions.values().stream()
                .filter(session -> session.roomName().equals(roomName))
                .filter(session -> presence.isPresent(roomName, session.identity()) || held.contains(session.identity()))
                .forEach(session -> {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("name", session.name());
                    entry.put("organization", session.organization());
                    entry.put("label", session.label());
                    names.put(session.identity(), entry);
                });
        return names;
    }

    // ---- inside ----

    private CallParticipant participant(CallGuestInviteEntity invite) {
        String identity = CallIdentity.ofKind(KIND, String.valueOf(invite.getId()), properties.identityKey());
        identities.put(identity, invite.getId());
        return new CallParticipant(identity, null, Set.of(CallRoles.GUEST));
    }

    // The safety rules, with the guest's waits as 409 so the page keeps the lobby and asks again.
    private void admit(CallRoomEntity room, CallParticipant guest) {
        CallDecision decision = rules.decide(room, guest);
        if (decision.outcome() == CallDecision.Outcome.WAIT) {
            throw new CallException(HttpStatus.CONFLICT, decision.reason());
        }
        if (decision.outcome() == CallDecision.Outcome.DENY) {
            throw new CallException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }

    private void remember(CallGuestInviteEntity invite, CallRoomEntity room, String identity, String keyHash) {
        Session old = sessions.put(invite.getId(), new Session(invite.getId(), room.getId(), room.getRoomName(), identity,
                invite.getGuestName(), invite.getOrganization() == null ? "" : invite.getOrganization(), invite.label(),
                keyHash));
        if (old != null && old.keyHash() != null) {
            keys.remove(old.keyHash());
        }
        if (keyHash != null) {
            keys.put(keyHash, invite.getId());
        }
        directory.publish(room.getRoomName());
    }

    // Once per invite: at its end, the guest leaves.
    private void scheduleEnd(CallGuestInviteEntity invite) {
        if (endings.add(invite.getId())) {
            Duration left = Duration.between(clock.instant(), invite.getEndsAt());
            long inviteId = invite.getId();
            scheduler.schedule(() -> {
                endings.remove(inviteId);
                end(inviteId);
            }, left.isNegative() ? Duration.ZERO : left);
        }
    }

    private void end(long inviteId) {
        identities.values().removeIf(id -> id == inviteId);
        Session session = sessions.remove(inviteId);
        if (session == null) {
            return;
        }
        if (session.keyHash() != null) {
            keys.remove(session.keyHash());
        }
        if (presence.isConnected(session.roomName(), session.identity())) {
            media.kick(session.roomName(), session.identity(), EXPIRED);
        }
        directory.publish(session.roomName());
    }

    private Session session(String principal) {
        Long inviteId = inviteIdOf(principal);
        Session session = inviteId == null ? null : sessions.get(inviteId);
        if (session == null || session.keyHash() == null) {
            throw new CallException(HttpStatus.UNAUTHORIZED, EXPIRED);
        }
        return session;
    }

    private Session meshSession(String principal) {
        relay();
        return session(principal);
    }

    private MeshRelay relay() {
        requireMesh();
        MeshRelay relay = mesh.get();
        if (relay == null) {
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE");
        }
        return relay;
    }

    private static Long inviteIdOf(String principal) {
        if (principal == null || !principal.startsWith(PRINCIPAL)) {
            return null;
        }
        try {
            return Long.valueOf(principal.substring(PRINCIPAL.length()));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
