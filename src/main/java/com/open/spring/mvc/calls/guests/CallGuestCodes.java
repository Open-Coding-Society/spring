package com.open.spring.mvc.calls.guests;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallIdentity;
import com.open.spring.mvc.calls.CallMedia;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomJpaRepository;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.calls.CallRules;
import com.open.spring.mvc.calls.CallScheduler;
import com.open.spring.mvc.calls.CallScreenGroup;
import com.open.spring.mvc.calls.CallSupervisor;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.lifecycle.CallLeft;
import com.open.spring.mvc.calls.security.CallKeys;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

/**
 * Silent Demo Night's door codes. A moderator of every booth room makes one for an event (after ticking that
 * media releases are on file), shown once on the TV and kept only as a SHA-256, for at most
 * calls.guests.code-hours. With it a guest's phone lists the booths and watches one: a pass for that room's
 * screen subgroup only (<group>/screen, no permissions, so only screens their presenters allowed and never a
 * camera or a microphone), only while a teacher is connected there, at most calls.guests.max-per-room at a
 * time. Booth guests are watchers, counted and never named; the last teacher leaving, a revoke or the code's
 * end sends them out. Galène only (503 MEDIA_UNAVAILABLE under mesh, which has no subgroup).
 */
@Service
public class CallGuestCodes {

    /** The watcher kind: CallDirectory lists it in display.destinations while guests watch. */
    public static final String KIND = "booth";
    static final String EXPIRED = "CODE_EXPIRED";
    static final String PRINCIPAL = "code:";
    static final int MAX_ROOMS = 20;
    static final Duration KEEP_FINISHED = Duration.ofDays(7);
    private static final String SLUG = "[a-z0-9][a-z0-9-]{0,79}";

    public record CodeRequest(String eventSlug, List<Long> roomIds, Integer hours, Boolean mediaReleaseOnFile) {}

    /** The new code, the only time it is answered: the TV shows it and its QR. */
    public record CodeCreated(Long id, String code, String eventSlug, List<Long> roomIds, Instant expiresAt) {}

    public record CodeView(Long id, String eventSlug, List<Long> roomIds, Instant expiresAt) {}

    /** One booth on the guest's phone: its team's room and what it is doing now. */
    public record Booth(Long roomId, String title, boolean live, boolean teacher, boolean showing, int watching) {}

    public record Booths(String eventSlug, Instant expiresAt, String media, int maxPerRoom, List<Booth> booths) {}

    /** Whose pass a booth guest holds: the code, the room, and when it was given. */
    private record Watching(long codeId, String roomName, Instant issuedAt) {}

    private final CallGuestCodeJpaRepository table;
    private final CallRoomService rooms;
    private final CallRoomJpaRepository roomRows;
    private final CallTokenService tokens;
    private final CallPresence presence;
    private final CallRules rules;
    private final CallMedia media;
    private final CallDirectory directory;
    private final CallsProperties properties;
    private final CallPolicySettings policy;
    private final CallGuestProperties guests;
    private final CallScheduler scheduler;
    private final Clock clock;
    private final Map<String, Watching> passes = new ConcurrentHashMap<>();
    private final Set<Long> expiring = ConcurrentHashMap.newKeySet();

    @Autowired
    public CallGuestCodes(CallGuestCodeJpaRepository table, CallRoomService rooms, CallRoomJpaRepository roomRows,
            CallTokenService tokens, CallPresence presence, CallRules rules, CallMedia media, CallDirectory directory,
            CallsProperties properties, CallPolicySettings policy, CallGuestProperties guests, CallScheduler scheduler) {
        this(table, rooms, roomRows, tokens, presence, rules, media, directory, properties, policy, guests, scheduler,
                Clock.systemUTC());
    }

    CallGuestCodes(CallGuestCodeJpaRepository table, CallRoomService rooms, CallRoomJpaRepository roomRows,
            CallTokenService tokens, CallPresence presence, CallRules rules, CallMedia media, CallDirectory directory,
            CallsProperties properties, CallPolicySettings policy, CallGuestProperties guests, CallScheduler scheduler,
            Clock clock) {
        this.table = table;
        this.rooms = rooms;
        this.roomRows = roomRows;
        this.tokens = tokens;
        this.presence = presence;
        this.rules = rules;
        this.media = media;
        this.directory = directory;
        this.properties = properties;
        this.policy = policy;
        this.guests = guests;
        this.scheduler = scheduler;
        this.clock = clock;
    }

    /**
     * POST /api/calls/guest-codes. 400 RELEASES_REQUIRED or CODE_NOT_VALID, 403 NOT_A_MODERATOR or NOT_A_MEMBER
     * for a room this moderator can't open, 404 GUESTS_OFF.
     */
    public CodeCreated create(Person person, CodeRequest body) {
        requireOn();
        requireModerator(person);
        if (body == null || !Boolean.TRUE.equals(body.mediaReleaseOnFile())) {
            throw new CallException(HttpStatus.BAD_REQUEST, "RELEASES_REQUIRED");
        }
        String slug = body.eventSlug() == null ? "" : body.eventSlug().trim();
        List<Long> ids = body.roomIds() == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(body.roomIds()));
        int hours = body.hours() == null ? guests.getCodeHours() : body.hours();
        if (!slug.matches(SLUG) || ids.isEmpty() || ids.size() > MAX_ROOMS || ids.contains(null)
                || hours < 1 || hours > guests.getCodeHours()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "CODE_NOT_VALID");
        }
        ids.forEach(id -> rooms.find(person, id)); // a moderator of every booth: 403 NOT_A_MEMBER otherwise
        Instant now = clock.instant();
        table.deleteFinishedBefore(now.minus(KEEP_FINISHED));
        for (int attempt = 0; attempt < 5; attempt++) {
            String code = CallGuestKeys.doorCode();
            CallGuestCodeEntity row = new CallGuestCodeEntity();
            row.setCodeHash(CallKeys.hash(code));
            row.setEventSlug(slug);
            row.setRooms(ids);
            row.setCreatedByUid(person.getUid());
            row.setAttestedAt(now);
            row.setCreatedAt(now);
            row.setExpiresAt(now.plus(Duration.ofHours(hours)));
            try {
                CallGuestCodeEntity saved = table.save(row);
                return new CodeCreated(saved.getId(), code, slug, ids, saved.getExpiresAt());
            } catch (DataIntegrityViolationException taken) {
                // the same code twice: draw another
            }
        }
        throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "CALLS_UNAVAILABLE");
    }

    /** GET /api/calls/guest-codes?event=: this moderator's codes still open (one event's), never the codes. */
    public List<CodeView> list(Person person, String event) {
        requireOn();
        requireModerator(person);
        String slug = event == null ? "" : event.trim();
        return table.findByCreatedByUidAndRevokedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(person.getUid(),
                        clock.instant()).stream()
                .filter(code -> slug.isEmpty() || slug.equals(code.getEventSlug()))
                .map(code -> new CodeView(code.getId(), code.getEventSlug(), code.rooms(), code.getExpiresAt()))
                .toList();
    }

    /** DELETE /api/calls/guest-codes/{id}: by its maker or staff; every guest watching on it leaves. */
    public void revoke(Person person, long id) {
        requireOn();
        requireModerator(person);
        CallGuestCodeEntity code = table.findById(id).orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, EXPIRED));
        if (!person.getUid().equals(code.getCreatedByUid()) && !CallRoles.isStaff(person)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_MODERATOR");
        }
        if (code.getRevokedAt() == null) {
            code.setRevokedAt(clock.instant());
            table.save(code);
        }
        sendOut(watching -> watching.codeId() == id, EXPIRED);
    }

    /** The key filter's principal for a typed door code ("code:<id>"), while it is open. */
    public Optional<String> principalFor(String typed) {
        String code = CallGuestKeys.normalizeCode(typed);
        if (code.length() != CallGuestKeys.CODE_LENGTH || !guests.isWatchEnabled()) {
            return Optional.empty();
        }
        return table.findByCodeHash(CallKeys.hash(code))
                .filter(row -> row.isOpen(clock.instant()))
                .map(row -> PRINCIPAL + row.getId());
    }

    /** POST /api/calls/guests/booths: the event's booths and what each is doing. */
    public Booths booths(String principal) {
        CallGuestCodeEntity code = codeOf(principal);
        List<Booth> booths = new ArrayList<>();
        for (Long roomId : code.rooms()) {
            roomRows.findById(roomId).ifPresent(room -> {
                String roomName = room.getRoomName();
                boolean live = !presence.present(roomName).isEmpty();
                boolean showing = presence.shown(roomName).stream().anyMatch(CallPresence.Shown::allowed);
                booths.add(new Booth(room.getId(), room.getTitle(), live, rules.hasSupervisor(roomName), showing,
                        watchersIn(roomName)));
            });
        }
        return new Booths(code.getEventSlug(), code.getExpiresAt(), properties.mediaName(), guests.getMaxPerRoom(), booths);
    }

    /**
     * POST /api/calls/guests/watch {roomId}: a watch-only pass into that booth's screen subgroup. 403
     * NOT_A_BOOTH, 409 WAITING_FOR_SUPERVISOR or WATCH_FULL, 503 MEDIA_UNAVAILABLE under mesh.
     */
    public CallTokenService.JoinToken watch(String principal, Long roomId) {
        CallGuestCodeEntity code = codeOf(principal);
        if (properties.isMesh() || !properties.getGalene().isConfigured()) {
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE");
        }
        if (roomId == null || !code.rooms().contains(roomId)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_BOOTH");
        }
        CallRoomEntity room = roomRows.findById(roomId).orElseThrow(() -> new CallException(HttpStatus.FORBIDDEN, "NOT_A_BOOTH"));
        String roomName = room.getRoomName();
        if (!rules.hasSupervisor(roomName)) {
            throw new CallException(HttpStatus.CONFLICT, CallSupervisor.WAITING_FOR_SUPERVISOR);
        }
        if (watchersIn(roomName) + pendingIn(roomName) >= guests.getMaxPerRoom()) {
            throw new CallException(HttpStatus.CONFLICT, "WATCH_FULL");
        }
        forgetUsedUp();
        String identity = CallIdentity.ofKind(KIND, code.getId() + "-" + CallGuestKeys.token(), properties.identityKey());
        presence.rememberWatcher(identity, new CallPresence.Watcher(KIND, null, Set.of(CallRoles.GUEST)));
        passes.put(identity, new Watching(code.getId(), roomName, clock.instant()));
        expireWith(code);
        return tokens.screenPass(roomName, identity, List.of());
    }

    /**
     * CallBoothPassGuard: a booth pass works only in its own room, while its code is open and a teacher is
     * connected there. A pass this service never gave is for the other guards.
     */
    public boolean admits(String identity, String roomName) {
        Watching watching = passes.get(identity);
        if (watching == null) {
            return true;
        }
        if (!watching.roomName().equals(roomName) || presence.watcherOf(identity) == null) {
            return false;
        }
        boolean open = table.findById(watching.codeId()).map(code -> code.isOpen(clock.instant())).orElse(false);
        return open && rules.hasSupervisor(roomName);
    }

    /** The last teacher left a booth: its guests stop watching at once. */
    @EventListener
    public void someoneLeft(CallLeft left) {
        if (left.supervisorsLeft() > 0) {
            return;
        }
        String roomName = left.room().getRoomName();
        sendOut(watching -> watching.roomName().equals(roomName), CallSupervisor.WAITING_FOR_SUPERVISOR);
    }

    /** The booth's call ended: its passes are done. */
    @EventListener
    public void ended(CallEnded ended) {
        String roomName = ended.room().getRoomName();
        passes.entrySet().removeIf(pass -> {
            boolean done = pass.getValue().roomName().equals(roomName);
            if (done) {
                presence.forgetWatcher(pass.getKey());
            }
            return done;
        });
    }

    // ---- inside ----

    // At the code's end, everyone watching on it stops (once per code, however many passes it gave).
    private void expireWith(CallGuestCodeEntity code) {
        long id = code.getId();
        if (expiring.add(id)) {
            Duration left = Duration.between(clock.instant(), code.getExpiresAt());
            scheduler.schedule(() -> {
                expiring.remove(id);
                sendOut(watching -> watching.codeId() == id, EXPIRED);
            }, left.isNegative() ? Duration.ZERO : left);
        }
    }

    // The pass stays listed (admits answers false for it once its watcher is forgotten) until it is too old
    // to use; see forgetUsedUp.
    private void sendOut(Predicate<Watching> which, String reason) {
        Set<String> rooms = new HashSet<>();
        passes.forEach((identity, watching) -> {
            if (which.test(watching) && presence.watcherOf(identity) != null) {
                if (presence.isConnected(watching.roomName(), identity)) {
                    media.kick(CallScreenGroup.of(watching.roomName()), identity, reason);
                }
                presence.forgetWatcher(identity);
                rooms.add(watching.roomName());
            }
        });
        rooms.forEach(directory::publish);
    }

    // Passes sent out, gone and too old for their token to be used again need no memory.
    private void forgetUsedUp() {
        Instant stale = clock.instant().minusSeconds(properties.getTokenTtlSeconds() * 2L);
        passes.entrySet().removeIf(pass -> presence.watcherOf(pass.getKey()) == null
                && pass.getValue().issuedAt().isBefore(stale)
                && !presence.isConnected(pass.getValue().roomName(), pass.getKey()));
    }

    private int watchersIn(String roomName) {
        return (int) presence.connectedWatchers(roomName).values().stream().filter(watcher -> KIND.equals(watcher.kind())).count();
    }

    // Passes given out that haven't arrived yet hold their place for the pass's lifetime.
    private int pendingIn(String roomName) {
        Map<String, CallPresence.Watcher> connected = presence.connectedWatchers(roomName);
        Instant fresh = clock.instant().minusSeconds(properties.getTokenTtlSeconds());
        return (int) passes.entrySet().stream()
                .filter(pass -> pass.getValue().roomName().equals(roomName) && pass.getValue().issuedAt().isAfter(fresh))
                .filter(pass -> !connected.containsKey(pass.getKey()) && presence.watcherOf(pass.getKey()) != null)
                .count();
    }

    private CallGuestCodeEntity codeOf(String principal) {
        requireOn();
        Long id = idOf(principal);
        return (id == null ? Optional.<CallGuestCodeEntity>empty() : table.findById(id))
                .filter(code -> code.isOpen(clock.instant()))
                .orElseThrow(() -> new CallException(HttpStatus.UNAUTHORIZED, EXPIRED));
    }

    private void requireOn() {
        if (!guests.isWatchEnabled()) {
            throw new CallException(HttpStatus.NOT_FOUND, "GUESTS_OFF");
        }
    }

    private void requireModerator(Person person) {
        if (policy.getModeratorRoles().stream().noneMatch(person::hasRole)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_MODERATOR");
        }
    }

    private static Long idOf(String principal) {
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
