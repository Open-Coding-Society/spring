package com.open.spring.mvc.calls.roomdevice;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallIdentity;
import com.open.spring.mvc.calls.CallMedia;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.calls.CallRules;
import com.open.spring.mvc.calls.CallState;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.GaleneTokens;
import com.open.spring.mvc.calls.MeshRelay;
import com.open.spring.mvc.calls.kit.CallServiceIdentities;
import com.open.spring.mvc.calls.pairing.CallDisplayClaimEntity;
import com.open.spring.mvc.calls.pairing.CallDisplayClaimJpaRepository;
import com.open.spring.mvc.calls.pairing.CallDisplayClaimService;
import com.open.spring.mvc.person.Person;

/**
 * The room joins the call (docs/calls-room-device.md). A paired TV with a camera and microphone may join
 * its room's call as the room itself, when calls.room-device.enabled is on and its teacher turned it on
 * for that TV. It is a service identity (RoomDeviceKind): it gets in only while a supervisor is
 * connected, it never counts as a person or a supervisor, and Spring sends it out with
 * WAITING_FOR_SUPERVISOR when the last supervisor leaves (CallServiceIdentities). Which TVs are turned
 * on is kept in memory, so a restart turns every room device off, the safe side.
 */
@Service
public class RoomDeviceService {

    /** GET and PUT /api/calls/displays/{id}/room-device. */
    public record State(boolean enabled) {}

    static final String UNPAIRED_REASON = "UNPAIRED";

    private final CallDisplayClaimJpaRepository claims;
    private final CallDisplayClaimService pairing;
    private final CallRoomService rooms;
    private final CallServiceIdentities services;
    private final RoomDeviceKind kind;
    private final CallPresence presence;
    private final CallRules rules;
    private final CallMedia media;
    private final CallsProperties properties;
    private final CallPolicySettings policy;
    private final RoomDeviceProperties settings;
    private final Clock clock;
    private final Map<Long, Boolean> turnedOn = new ConcurrentHashMap<>();
    private final Map<String, Long> screenOf = new ConcurrentHashMap<>();

    @Autowired
    public RoomDeviceService(CallDisplayClaimJpaRepository claims, CallDisplayClaimService pairing, CallRoomService rooms,
            CallServiceIdentities services, RoomDeviceKind kind, CallPresence presence, CallRules rules, CallMedia media,
            CallsProperties properties, CallPolicySettings policy, RoomDeviceProperties settings) {
        this(claims, pairing, rooms, services, kind, presence, rules, media, properties, policy, settings, Clock.systemUTC());
    }

    public RoomDeviceService(CallDisplayClaimJpaRepository claims, CallDisplayClaimService pairing, CallRoomService rooms,
            CallServiceIdentities services, RoomDeviceKind kind, CallPresence presence, CallRules rules, CallMedia media,
            CallsProperties properties, CallPolicySettings policy, RoomDeviceProperties settings, Clock clock) {
        this.claims = claims;
        this.pairing = pairing;
        this.rooms = rooms;
        this.services = services;
        this.kind = kind;
        this.presence = presence;
        this.rules = rules;
        this.media = media;
        this.properties = properties;
        this.policy = policy;
        this.settings = settings;
        this.clock = clock;
    }

    public State get(Person person, long screenId) {
        mine(person, screenId);
        return new State(isOn(screenId));
    }

    /** Turns the room device on or off for one paired TV; off sends it out of the call at once. */
    public State set(Person person, long screenId, boolean enabled) {
        CallDisplayClaimEntity claim = mine(person, screenId);
        if (enabled) {
            turnedOn.put(screenId, Boolean.TRUE);
        } else {
            turnedOn.remove(screenId);
            String identity = identityOf(claim);
            screenOf.remove(identity);
            pairing.roomOf(claim).ifPresent(room -> media.kick(room.getRoomName(), identity, UNPAIRED_REASON));
            services.forget(identity);
        }
        return new State(isOn(screenId));
    }

    public boolean isOn(long screenId) {
        return settings.isEnabled() && turnedOn.containsKey(screenId);
    }

    /**
     * For CallDisplayPassService: a pass into the room's own call with present permission, for a paired TV
     * that asks to join (?join=1) while its room's call is live, its room device is on and a supervisor is
     * connected. Under the mesh it takes a place of its own (none when the call is full). Empty otherwise,
     * and the TV gets only its usual watch pass. The caller has already checked the TV is paired.
     */
    public Optional<CallTokenService.JoinToken> presentPass(long screenId, CallRoomEntity room) {
        if (!isOn(screenId) || room.getState() != CallState.LIVE
                || !rules.hasSupervisor(room.getRoomName())) {
            return Optional.empty();
        }
        String roomName = room.getRoomName();
        if (properties.isMesh()) {
            // a place of its own among calls.mesh.max-people: a full call gets no room device
            if (!(media instanceof MeshRelay mesh)) {
                return Optional.empty();
            }
            String identity = registered(screenId);
            try {
                return Optional.of(new CallTokenService.JoinToken("mesh", String.valueOf(room.getId()), mesh.issuePass(roomName, identity),
                        properties.getTokenTtlSeconds(), false, CallsProperties.MESH, properties.getMesh().iceServers()));
            } catch (CallException full) {
                return Optional.empty();
            }
        }
        CallsProperties.Galene galene = properties.getGalene();
        if (!galene.isConfigured()) {
            return Optional.empty();
        }
        String identity = registered(screenId);
        return Optional.of(new CallTokenService.JoinToken(galene.endpoint(), galene.groupOf(roomName),
                GaleneTokens.pass(properties, identity, roomName, List.of("present")), properties.getTokenTtlSeconds(), false,
                CallsProperties.GALENE, null));
    }

    /** Whether a room device is connected to this room's call now: the TV and every call page say so. */
    public boolean isLive(String roomName) {
        return presence.connectedServices(roomName).values().stream().anyMatch(service -> RoomDeviceKind.KIND.equals(service.kind()));
    }

    /**
     * For RoomDevicePassGuard: a room device's pass gets in only while its TV is still paired with this
     * room and its room device is still on. Any other pass is for the other guards.
     */
    public boolean admits(String identity, String roomName) {
        Long screenId = screenOf.get(identity);
        if (screenId == null) {
            return true;
        }
        Instant now = clock.instant();
        return isOn(screenId) && claims.findById(screenId).filter(claim -> claim.isPaired(now)).flatMap(pairing::roomOf)
                .map(room -> room.getRoomName().equals(roomName)).orElse(false);
    }

    private String identityOf(CallDisplayClaimEntity claim) {
        return CallIdentity.ofKind(RoomDeviceKind.KIND, key(claim.getId()), properties.identityKey());
    }

    private String registered(long screenId) {
        String identity = services.register(kind, key(screenId)).identity();
        screenOf.put(identity, screenId);
        return identity;
    }

    private static String key(long screenId) {
        return "screen-" + screenId;
    }

    // The teacher who paired the TV, or a moderator who may join the TV's room; anyone else 403 NOT_YOURS.
    private CallDisplayClaimEntity mine(Person person, long screenId) {
        if (!settings.isEnabled()) {
            throw new CallException(HttpStatus.NOT_FOUND, "ROOM_DEVICE_OFF");
        }
        Instant now = clock.instant();
        CallDisplayClaimEntity claim = claims.findById(screenId).filter(row -> row.isPaired(now))
                .orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "SCREEN_NOT_FOUND"));
        if (person.getUid() != null && person.getUid().equals(claim.getClaimedByUid())) {
            return claim;
        }
        boolean moderator = policy.getModeratorRoles().stream().anyMatch(person::hasRole);
        Optional<CallRoomEntity> room = pairing.roomOf(claim);
        if (moderator && room.isPresent()) {
            rooms.find(person, room.get().getId()); // 403 NOT_A_MEMBER unless they may join that room
            return claim;
        }
        throw new CallException(HttpStatus.FORBIDDEN, "NOT_YOURS");
    }
}
