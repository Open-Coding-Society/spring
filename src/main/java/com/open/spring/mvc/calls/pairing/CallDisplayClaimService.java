package com.open.spring.mvc.calls.pairing;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallConnectionService;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallIdentity;
import com.open.spring.mvc.calls.CallMedia;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomJpaRepository;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.calls.CallScreenGroup;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.CallsProperties.Display.KeepPaired;
import com.open.spring.mvc.calls.security.CallKeys;
import com.open.spring.mvc.calls.security.CallRateLimits;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

/**
 * Classroom TVs paired with a code. A TV with no login asks for a code and a key (POST
 * /api/calls/displays/codes); a teacher types the code on their own device to pair the TV with a class's
 * or team's room until the end of the school day (PairingHours); the TV's key then reads that room's
 * feed and, on Galène, gets a watch pass for its screen subgroup. Only SHA-256 hashes of codes and keys
 * are kept, and neither is ever logged. Every bad code answers the same 404 CODE_NOT_VALID. Unpairing,
 * moving or the pairing running out sends the TV out of the call, and its pass guard refuses any pass it
 * still holds.
 */
@Service
public class CallDisplayClaimService {

    /** The kind in a paired screen's pass identity: CallIdentity.ofKind("screen", its id). */
    public static final String SCREEN_KIND = "screen";
    /** The longest name a teacher may give a screen. */
    public static final int NAME_MAX = 60;

    private static final Logger logger = LoggerFactory.getLogger(CallDisplayClaimService.class);
    private static final int CODE_TRIES = 5;
    private static final String MOVED = "MOVED";

    /** A new TV's code, its key and when the code runs out; the TV asks for its pass every passPollSeconds. */
    public record Code(String code, String deviceKey, Instant codeExpiresAt, int passPollSeconds) {}

    /** POST /claim: the code on the TV, the room to pair it with, how long, and what to call it. */
    public record ClaimRequest(String code, String contextType, String contextKey, String keepPaired, String name) {}

    /** PUT /{id}: a new name, a new room, or renew (until the end of today again). Absent fields stay. */
    public record ScreenChange(String name, String contextType, String contextKey, Boolean renew, String keepPaired) {}

    /** A paired screen as its teacher sees it. lastStatus is null until the TV first asks for its feed. */
    public record Screen(long id, String name, CallDisplayRooms.Room room, Instant claimedAt, Instant expiresAt,
            boolean mine, CallDisplayScreens.Status lastStatus) {}

    /** GET /api/calls/displays: my screens, the rooms I can pair with, and how long I may keep one paired. */
    public record Screens(List<Screen> screens, List<CallDisplayRooms.Room> rooms, List<String> keepPairedOptions) {}

    private final CallDisplayClaimJpaRepository table;
    private final CallRoomService roomService;
    private final CallRoomJpaRepository rooms;
    private final CallMedia media;
    private final CallPresence presence;
    private final CallDisplayRooms pairable;
    private final CallDisplayScreens screens;
    private final CallDisplayPolls polls;
    private final CallsProperties properties;
    private final CallPolicySettings policy;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Deque<Instant>> codesByAddress = new HashMap<>();

    @Autowired
    public CallDisplayClaimService(CallDisplayClaimJpaRepository table, CallRoomService roomService,
            CallRoomJpaRepository rooms, CallMedia media, CallPresence presence, CallDisplayRooms pairable,
            CallDisplayScreens screens, CallDisplayPolls polls, CallsProperties properties, CallPolicySettings policy) {
        this(table, roomService, rooms, media, presence, pairable, screens, polls, properties, policy, Clock.systemUTC());
    }

    public CallDisplayClaimService(CallDisplayClaimJpaRepository table, CallRoomService roomService,
            CallRoomJpaRepository rooms, CallMedia media, CallPresence presence, CallDisplayRooms pairable,
            CallDisplayScreens screens, CallDisplayPolls polls, CallsProperties properties, CallPolicySettings policy,
            Clock clock) {
        this.table = table;
        this.roomService = roomService;
        this.rooms = rooms;
        this.media = media;
        this.presence = presence;
        this.pairable = pairable;
        this.screens = screens;
        this.polls = polls;
        this.properties = properties;
        this.policy = policy;
        this.clock = clock;
    }

    // ---- a TV's code ----

    /**
     * A new code and key for a TV that asked from this address. One address opens at most
     * calls.display.open-codes-per-address codes in a code's life, and at most open-codes-max codes wait
     * at once across every address: 429 TOO_MANY_CODES past either.
     */
    public Code openCode(String address) {
        requirePairing();
        Instant now = clock.instant();
        CallsProperties.Display display = properties.getDisplay();
        Duration life = Duration.ofMinutes(display.getCodeMinutes());
        Duration wait = reserveForAddress(address, now, life, display.getOpenCodesPerAddress());
        if (!wait.isZero()) {
            throw new CallException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_CODES", CallRateLimits.retryAfterSeconds(wait));
        }
        if (table.countByClaimedAtIsNullAndCodeExpiresAtAfter(now) >= display.getOpenCodesMax()) {
            throw new CallException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_CODES", 30);
        }
        String code = unusedCode(now);
        String key = CallDisplayCodes.newKey(random);
        Instant expires = now.plus(life);
        table.save(CallDisplayClaimEntity.waiting(CallKeys.hash(code), CallKeys.hash(key), now, expires));
        return new Code(code, key, expires, Math.max(1, properties.getDisplays().getPassPollSeconds()));
    }

    // A code no waiting TV shows now, so typing it can only pair one TV.
    private String unusedCode(Instant now) {
        for (int i = 0; i < CODE_TRIES; i++) {
            String code = CallDisplayCodes.newCode(random);
            if (table.findByCodeHashAndClaimedAtIsNullAndCodeExpiresAtAfter(CallKeys.hash(code), now).isEmpty()) {
                return code;
            }
        }
        throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "CALLS_UNAVAILABLE");
    }

    // Counts a code against this address, in one step so two requests at once can't both take the last one:
    // Duration.ZERO, or how long until the address's oldest code in the last life runs out.
    private synchronized Duration reserveForAddress(String address, Instant now, Duration life, int cap) {
        Instant cutoff = now.minus(life);
        if (codesByAddress.size() > 1000) {
            codesByAddress.values().removeIf(opened -> opened.isEmpty() || !opened.peekLast().isAfter(cutoff));
        }
        Deque<Instant> opened = codesByAddress.computeIfAbsent(address, any -> new ArrayDeque<>());
        while (!opened.isEmpty() && !opened.peekFirst().isAfter(cutoff)) {
            opened.pollFirst();
        }
        if (opened.size() >= cap) {
            return Duration.between(now, opened.peekFirst().plus(life));
        }
        opened.addLast(now);
        return Duration.ZERO;
    }

    // ---- a TV's key ----

    /** The screen this key belongs to while its code can still be typed or it is paired. */
    public Optional<CallDisplayClaimEntity> usable(String key) {
        if (!CallDisplayCodes.looksLikeAKey(key)) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return table.findBySecretHash(CallKeys.hash(key))
                .filter(claim -> CallKeys.matches(key, claim.getSecretHash()))
                .filter(claim -> claim.isWaiting(now) || claim.isPaired(now));
    }

    /** The name this screen's passes carry inside the call, never a person's. */
    public String identityOf(CallDisplayClaimEntity claim) {
        return CallIdentity.ofKind(SCREEN_KIND, String.valueOf(claim.getId()), properties.identityKey());
    }

    /** The room this screen is paired with. */
    public Optional<CallRoomEntity> roomOf(CallDisplayClaimEntity claim) {
        if (claim.getContextType() == null || claim.getContextKey() == null) {
            return Optional.empty();
        }
        return rooms.findByContextTypeAndContextKey(claim.getContextType(), claim.getContextKey());
    }

    /**
     * Whether a pass arriving in this room may stay: a screen's pass only while that screen is still paired
     * with this room. Any other pass is for the other guards to judge.
     */
    public boolean admits(String identity, String roomName) {
        OptionalLong screenId = screens.screenOf(identity);
        if (screenId.isEmpty()) {
            return true;
        }
        if (!properties.getDisplay().isPairingEnabled()) {
            return false;
        }
        Instant now = clock.instant();
        return table.findById(screenId.getAsLong())
                .filter(claim -> claim.isPaired(now))
                .flatMap(this::roomOf)
                .map(room -> room.getRoomName().equals(roomName))
                .orElse(false);
    }

    // ---- a teacher's screens ----

    /** Pairs the TV showing this code with a room. Only a moderator who may be in the room can. */
    public Screen claim(Person teacher, ClaimRequest request) {
        requirePairing();
        requireModerator(teacher);
        CallContextType type = pairableType(request.contextType());
        keepPaired(request.keepPaired());
        String name = cleanName(request.name());
        Instant now = clock.instant();
        CallDisplayClaimEntity waiting = CallDisplayCodes.normalize(request.code())
                .flatMap(code -> table.findByCodeHashAndClaimedAtIsNullAndCodeExpiresAtAfter(CallKeys.hash(code), now)
                        .stream().findFirst())
                .orElseThrow(CallDisplayClaimService::codeNotValid);
        CallRoomEntity room = open(teacher, type, request.contextKey());
        Instant until = PairingHours.until(now, properties.getDisplay().getClaimHours(), properties.schoolZone());
        if (table.pair(waiting.getId(), teacher.getUid(), room.getContextType(), room.getContextKey(), name, now, until) != 1) {
            throw codeNotValid(); // another teacher typed it first, or it ran out just now
        }
        CallDisplayClaimEntity paired = table.findById(waiting.getId()).orElseThrow(CallDisplayClaimService::codeNotValid);
        return screen(paired, teacher, room.getTitle());
    }

    /** My paired screens (every screen, for an admin), newest first, and the rooms I can pair with. */
    public Screens list(Person person) {
        requirePairing();
        requireModerator(person);
        Instant now = clock.instant();
        List<CallDisplayRooms.Room> mine = pairable.forPerson(person);
        Map<String, String> titles = mine.stream()
                .collect(Collectors.toMap(room -> room.contextType() + ":" + room.contextKey(), CallDisplayRooms.Room::title,
                        (first, second) -> first));
        List<CallDisplayClaimEntity> paired = isAdmin(person)
                ? table.findByClaimedAtIsNotNullAndRevokedAtIsNullAndExpiresAtAfterOrderByClaimedAtDesc(now)
                : table.findByClaimedByUidAndClaimedAtIsNotNullAndRevokedAtIsNullAndExpiresAtAfterOrderByClaimedAtDesc(
                        person.getUid(), now);
        List<Screen> list = paired.stream()
                .map(claim -> screen(claim, person, titles.get(claim.getContextType().name() + ":" + claim.getContextKey())))
                .toList();
        return new Screens(list, mine, keepPairedOptions());
    }

    /** Renames a screen, moves it to another room, or renews it until the end of today. Its owner or an admin only. */
    public Screen update(Person person, long id, ScreenChange change) {
        requirePairing();
        requireModerator(person);
        CallDisplayClaimEntity claim = owned(person, id);
        Instant now = clock.instant();
        if (change.name() != null) {
            claim.setName(cleanName(change.name()));
        }
        String title = null;
        if (change.contextType() != null || change.contextKey() != null) {
            CallContextType type = pairableType(change.contextType());
            CallRoomEntity room = open(person, type, change.contextKey());
            title = room.getTitle();
            if (room.getContextType() != claim.getContextType() || !room.getContextKey().equals(claim.getContextKey())) {
                sendOut(claim, MOVED);
                presence.forgetFeed(identityOf(claim));
                claim.setContextType(room.getContextType());
                claim.setContextKey(room.getContextKey());
            }
        }
        if (Boolean.TRUE.equals(change.renew())) {
            keepPaired(change.keepPaired());
            claim.setExpiresAt(PairingHours.until(now, properties.getDisplay().getClaimHours(), properties.schoolZone()));
        }
        CallDisplayClaimEntity saved = table.save(claim);
        return screen(saved, person, title);
    }

    /** Unpairs a screen: it is sent out of the call, and its key and any pass it holds stop working. */
    public void unpair(Person person, long id) {
        requirePairing();
        requireModerator(person);
        CallDisplayClaimEntity claim = owned(person, id);
        claim.setRevokedAt(clock.instant());
        table.save(claim);
        sendOut(claim, CallConnectionService.UNPAIRED);
        String identity = identityOf(claim);
        presence.forgetFeed(identity);
        screens.forgetStatus(claim.getId());
        polls.forget(claim.getId());
    }

    /** 404 pairing_disabled while calls.display.pairing-enabled is false. */
    public void requirePairing() {
        if (!properties.getDisplay().isPairingEnabled()) {
            throw new CallException(HttpStatus.NOT_FOUND, "pairing_disabled");
        }
    }

    /**
     * The night's clean-up at 03:30 school time, when no pairing is still going (PairingHours): deletes the
     * finished rows and forgets the screens that are gone.
     */
    @Scheduled(cron = "0 30 3 * * *", zone = "${calls.school-timezone:America/Los_Angeles}")
    public void purge() {
        if (!properties.isEnabled()) {
            return;
        }
        Instant now = clock.instant();
        try {
            int deleted = table.deleteFinishedBefore(now);
            Set<Long> stillPaired = table.findByClaimedAtIsNotNullAndRevokedAtIsNullAndExpiresAtAfterOrderByClaimedAtDesc(now)
                    .stream().map(CallDisplayClaimEntity::getId).collect(Collectors.toSet());
            for (String identity : screens.keepOnly(stillPaired)) {
                presence.forgetDisplay(identity);
                presence.forgetFeed(identity);
            }
            polls.keepOnly(stillPaired);
            synchronized (this) {
                codesByAddress.clear();
            }
            logger.info("The night's clean-up removed {} finished TV pairings", deleted);
        } catch (DataAccessException e) {
            logger.warn("The night's clean-up of TV pairings could not run: {}", e.getMessage());
        }
    }

    // ---- helpers ----

    private CallDisplayClaimEntity owned(Person person, long id) {
        Instant now = clock.instant();
        CallDisplayClaimEntity claim = table.findById(id).filter(found -> found.isPaired(now))
                .orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "SCREEN_NOT_FOUND"));
        if (!person.getUid().equals(claim.getClaimedByUid()) && !isAdmin(person)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_YOURS");
        }
        return claim;
    }

    // Opens the room for this person, keeping the purpose an idle room already has.
    private CallRoomEntity open(Person person, CallContextType type, String key) {
        if (key == null || key.isBlank()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "UNKNOWN_CONTEXT");
        }
        String purpose = rooms.findByContextTypeAndContextKey(type, key).map(CallRoomEntity::getPurpose).orElse(null);
        return roomService.openFor(person, type, key, purpose);
    }

    // Sends a screen's passes out of its room and the room's screen subgroup with this reason.
    private void sendOut(CallDisplayClaimEntity claim, String reason) {
        roomOf(claim).ifPresent(room -> {
            String identity = identityOf(claim);
            media.kick(CallScreenGroup.of(room.getRoomName()), identity, reason);
            media.kick(room.getRoomName(), identity, reason);
        });
    }

    private Screen screen(CallDisplayClaimEntity claim, Person viewer, String title) {
        String roomTitle = title;
        if (roomTitle == null) {
            roomTitle = roomOf(claim).map(CallRoomEntity::getTitle).orElse(claim.getContextKey());
        }
        CallDisplayRooms.Room room = new CallDisplayRooms.Room(claim.getContextType().name(), claim.getContextKey(), roomTitle);
        String name = claim.getName() == null ? roomTitle : claim.getName();
        return new Screen(claim.getId(), name, room, claim.getClaimedAt(), claim.getExpiresAt(),
                viewer.getUid().equals(claim.getClaimedByUid()), screens.lastStatus(claim.getId()).orElse(null));
    }

    private void requireModerator(Person person) {
        if (policy.getModeratorRoles().stream().noneMatch(person::hasRole)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_MODERATOR");
        }
    }

    private static boolean isAdmin(Person person) {
        return person.hasRole(CallRoles.ADMIN);
    }

    private static CallContextType pairableType(String name) {
        CallContextType type = CallContextType.from(name);
        if (type == CallContextType.DM) {
            throw new CallException(HttpStatus.BAD_REQUEST, "DM_HAS_NO_DISPLAY");
        }
        return type;
    }

    // TODAY unless calls.display.keep-paired-options allows the one asked for: 400 KEEP_PAIRED_NOT_ALLOWED.
    private KeepPaired keepPaired(String asked) {
        if (asked == null || asked.isBlank()) {
            return KeepPaired.TODAY;
        }
        String wanted = asked.trim().toUpperCase(Locale.ROOT);
        return properties.getDisplay().getKeepPairedOptions().stream()
                .filter(option -> option.name().equals(wanted))
                .findFirst()
                .orElseThrow(() -> new CallException(HttpStatus.BAD_REQUEST, "KEEP_PAIRED_NOT_ALLOWED"));
    }

    private List<String> keepPairedOptions() {
        return properties.getDisplay().getKeepPairedOptions().stream().map(KeepPaired::name).toList();
    }

    // A screen's name: plain text of at most NAME_MAX characters, or null (the room's name) when blank.
    private static String cleanName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String trimmed = name.strip();
        if (trimmed.length() > NAME_MAX || trimmed.chars().anyMatch(Character::isISOControl)) {
            throw new CallException(HttpStatus.BAD_REQUEST, "NAME_NOT_VALID");
        }
        return trimmed;
    }

    private static CallException codeNotValid() {
        return new CallException(HttpStatus.NOT_FOUND, "CODE_NOT_VALID");
    }
}
