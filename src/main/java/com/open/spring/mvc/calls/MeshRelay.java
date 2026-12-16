package com.open.spring.mvc.calls;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * Calls with no media server: each browser sends its camera, microphone and screen straight to
 * every other browser in the call (WebRTC), and Spring only passes the messages they need to find
 * each other (offers, answers and network candidates). Spring stays the one that decides who is in
 * the room, as with Galène: a page joins with a one-use pass from CallTokenService, the join goes
 * through CallConnectionService's checks like a Galène join, and only Spring can send someone out or
 * name the room's people.
 * <p>
 * Pages send to Spring over REST (CallMeshRestController, signed in) and hear from it on the chat
 * socket, on {@code /topic/call-mesh/<inbox>}: an inbox is a random name Spring hands only to the
 * page that joined, the chat socket refuses wildcard subscriptions (DirectMessageTopicGuard), and no
 * page may send to a topic, so nobody else can read or fake what arrives there.
 * <p>
 * A page says it is still there every few seconds (calls.mesh.heartbeat-seconds); one silent for
 * three of those has left, so a closed laptop doesn't stay in the call. Everything is in memory: a
 * restart ends every mesh call, and the pages offer Rejoin.
 */
@Component
@ConditionalOnProperty(prefix = "calls", name = "media", havingValue = "mesh", matchIfMissing = true)
public class MeshRelay implements CallMedia {

    public static final String TOPIC = "/topic/call-mesh/";
    /** The largest offer, answer or candidate Spring passes on; a real one is a few kilobytes. */
    static final int MAX_SIGNAL_CHARS = 64 * 1024;

    private static final Logger logger = LoggerFactory.getLogger(MeshRelay.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * What a join gives the page: its names, who is already there, the room's people (the envelope's
     * people, as before the envelope) and the whole room envelope (CallDirectory), and its heartbeat.
     */
    public record Joined(String connection, String identity, String inbox, List<Map<String, Object>> peers,
            Map<String, Object> people, Map<String, Object> room, int heartbeatSeconds) {
    }

    private record Pass(String room, String identity, Instant expires) {
    }

    /**
     * One page (a browser tab) in a call. A share-only connection is a person's second one that only
     * sends their screen: it takes a place of its own toward calls.mesh.max-people, and it ends with them.
     */
    private static final class Connection {
        final String id;
        final String identity;
        final String inbox;
        final boolean shareOnly;
        Instant lastSeen;
        Map<String, Object> state = Map.of();

        Connection(String id, String identity, String inbox, Instant lastSeen, boolean shareOnly) {
            this.id = id;
            this.identity = identity;
            this.inbox = inbox;
            this.lastSeen = lastSeen;
            this.shareOnly = shareOnly;
        }
    }

    private static final class Room {
        final Map<String, Connection> connections = new LinkedHashMap<>();
        Map<String, Object> people = Map.of();
        Map<String, Object> envelope = Map.of();
    }

    private final CallsProperties properties;
    private final CallScheduler scheduler;
    private final Clock clock;
    private final Supplier<GaleneEvents> events;
    private final BiConsumer<String, Object> send;
    private final Map<String, Pass> passes = new HashMap<>();
    private final Map<String, Room> rooms = new HashMap<>();
    // Joins in progress: a kick of one of these is the join's answer, not a frame to its inbox.
    private final Map<String, String[]> pendingKicks = new HashMap<>();
    private boolean sweeping;

    @Autowired
    public MeshRelay(CallsProperties properties, CallScheduler scheduler, ObjectProvider<GaleneEvents> events,
            SimpMessagingTemplate messaging) {
        this(properties, scheduler, Clock.systemUTC(), events::getObject, messaging::convertAndSend);
    }

    MeshRelay(CallsProperties properties, CallScheduler scheduler, Clock clock, Supplier<GaleneEvents> events,
            BiConsumer<String, Object> send) {
        this.properties = properties;
        this.scheduler = scheduler;
        this.clock = clock;
        this.events = events;
        this.send = send;
    }

    // ---- CallMedia: what the call services ask of the video's carrier ----

    /** Spring always knows who is in a mesh call, so a pass needs no waiting. */
    @Override
    public void ready(String room) {
        // Nothing to wait for: every join and leave goes through Spring.
    }

    /** After a restart nobody is in any mesh call (it went through Spring), so a live room has emptied. */
    @Override
    public void watch(String room) {
        scheduler.schedule(() -> report(() -> events.get().synced(room, Map.of()), room), Duration.ZERO);
    }

    @Override
    public boolean kick(String room, String identity, String reason) {
        List<Connection> out = new ArrayList<>();
        synchronized (this) {
            Room entry = rooms.get(room);
            if (entry != null) {
                entry.connections.values().removeIf(c -> {
                    boolean match = c.identity.equals(identity);
                    if (match) {
                        out.add(c);
                    }
                    return match;
                });
            }
        }
        out.forEach(c -> sentOut(room, c, reason));
        return true;
    }

    @Override
    public boolean kickConnection(String room, String connection, String reason) {
        Connection out;
        synchronized (this) {
            Room entry = rooms.get(room);
            out = entry == null ? null : entry.connections.remove(connection);
        }
        if (out != null) {
            sentOut(room, out, reason);
        }
        return true;
    }

    /**
     * Sends the room envelope as two frames: people (the envelope's people only, which MeshRoom has read
     * since before the envelope) and room (the whole envelope). A page joining later gets both with its join.
     */
    @Override
    public boolean publish(String room, Map<String, Object> envelope) {
        List<String> inboxes;
        Map<String, Object> people = peopleOf(envelope);
        synchronized (this) {
            Room entry = rooms.get(room);
            if (entry == null) {
                return true; // nobody to tell; a page joining later gets the envelope with its join
            }
            entry.people = people;
            entry.envelope = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(envelope));
            inboxes = entry.connections.values().stream().map(c -> c.inbox).toList();
        }
        Map<String, Object> peopleFrame = Map.of("type", "people", "people", people);
        Map<String, Object> roomFrame = Map.of("type", "room", "room", envelope);
        inboxes.forEach(inbox -> {
            deliver(inbox, peopleFrame);
            deliver(inbox, roomFrame);
        });
        return true;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> peopleOf(Map<String, Object> envelope) {
        Object people = envelope.get("people");
        return people instanceof Map<?, ?> map
                ? java.util.Collections.unmodifiableMap(new LinkedHashMap<>((Map<String, Object>) map))
                : Map.of();
    }

    /** An app message (a relay post) as an inbox frame {type: "relay", ...} to everyone in the call, or to one person's connections. */
    @Override
    public boolean relay(String room, Map<String, Object> message, String toIdentity, boolean screenToo) {
        List<String> inboxes;
        synchronized (this) {
            Room entry = rooms.get(room);
            if (entry == null) {
                return false;
            }
            inboxes = entry.connections.values().stream()
                    .filter(c -> toIdentity == null || c.identity.equals(toIdentity))
                    .map(c -> c.inbox).toList();
        }
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "relay");
        frame.putAll(message);
        inboxes.forEach(inbox -> deliver(inbox, frame));
        return true;
    }

    /** The people with a share-only connection in the room. */
    @Override
    public synchronized Set<String> shareOnly(String room) {
        Room entry = rooms.get(room);
        if (entry == null) {
            return Set.of();
        }
        Set<String> sharing = new LinkedHashSet<>();
        entry.connections.values().stream().filter(c -> c.shareOnly).forEach(c -> sharing.add(c.identity));
        return sharing;
    }

    @Override
    public void end(String room) {
        List<Connection> out;
        synchronized (this) {
            Room entry = rooms.remove(room);
            out = entry == null ? List.of() : new ArrayList<>(entry.connections.values());
        }
        out.forEach(c -> deliver(c.inbox, Map.of("type", "kicked", "reason", "ENDED")));
    }

    // ---- Passes ----

    /**
     * A one-use pass into the room for this identity, good for calls.token-ttl-seconds. 403 ROOM_FULL
     * when calls.mesh.max-people others are already in the call.
     */
    public synchronized String issuePass(String room, String identity) {
        checkRoomFor(room, identity, false);
        Instant now = clock.instant();
        passes.values().removeIf(pass -> !pass.expires().isAfter(now));
        String token = random(32);
        passes.put(token, new Pass(room, identity, now.plusSeconds(properties.getTokenTtlSeconds())));
        return token;
    }

    // ---- What pages send (CallMeshRestController) ----

    /**
     * A page joins with its pass. The join goes through CallConnectionService like any other; if it
     * sends the page straight back out (removed, paused, or the rules make it wait), the answer is
     * 403 with that reason and nobody else hears of it. 403 PASS_REJECTED for a pass that is unknown,
     * used, out of date, or someone else's, and ROOM_FULL when the call has no room for one more.
     */
    public Joined join(String room, String identity, String token) {
        return join(room, identity, token, false);
    }

    /**
     * A join, or with shareOnly a person's second connection that only sends their screen: 403
     * NOT_IN_CALL unless they are already in the call, 409 ALREADY_SHARING when they have one, and
     * ROOM_FULL when it would pass calls.mesh.max-people, since it takes a place of its own.
     */
    public Joined join(String room, String identity, String token, boolean shareOnly) {
        Connection joining;
        synchronized (this) {
            Pass pass = token == null ? null : passes.remove(token);
            if (pass == null || !pass.room().equals(room) || !pass.identity().equals(identity)
                    || !pass.expires().isAfter(clock.instant())) {
                throw new CallException(HttpStatus.FORBIDDEN, "PASS_REJECTED");
            }
            if (shareOnly) {
                Room entry = rooms.get(room);
                java.util.Collection<Connection> inRoom = entry == null ? List.of() : entry.connections.values();
                if (inRoom.stream().noneMatch(c -> c.identity.equals(identity) && !c.shareOnly)) {
                    throw new CallException(HttpStatus.FORBIDDEN, "NOT_IN_CALL");
                }
                if (inRoom.stream().anyMatch(c -> c.identity.equals(identity) && c.shareOnly)) {
                    throw new CallException(HttpStatus.CONFLICT, "ALREADY_SHARING");
                }
            }
            checkRoomFor(room, identity, shareOnly);
            joining = new Connection(random(16), identity, random(24), clock.instant(), shareOnly);
            rooms.computeIfAbsent(room, key -> new Room()).connections.put(joining.id, joining);
            startSweeping();
        }
        String refused = refusalOf(room, joining);
        if (refused != null) {
            synchronized (this) {
                Room entry = rooms.get(room);
                if (entry != null && entry.connections.isEmpty()) {
                    rooms.remove(room);
                }
            }
            throw new CallException(HttpStatus.FORBIDDEN, refused);
        }
        List<Map<String, Object>> peers = new ArrayList<>();
        List<String> others = new ArrayList<>();
        Map<String, Object> people;
        Map<String, Object> envelope;
        synchronized (this) {
            Room entry = rooms.get(room);
            if (entry == null || !entry.connections.containsKey(joining.id)) {
                // A moderator ended the call or sent them out in the moment since: they never got in.
                throw new CallException(HttpStatus.FORBIDDEN, entry == null ? "ENDED" : CallConnectionService.REJOIN);
            }
            for (Connection other : entry.connections.values()) {
                if (other != joining) {
                    peers.add(peerView(other));
                    others.add(other.inbox);
                }
            }
            people = entry.people;
            envelope = entry.envelope;
        }
        Map<String, Object> arrived = new LinkedHashMap<>();
        arrived.put("type", "peer-joined");
        arrived.putAll(peerView(joining));
        others.forEach(inbox -> deliver(inbox, arrived));
        return new Joined(joining.id, joining.identity, joining.inbox, peers, people, envelope,
                properties.getMesh().getHeartbeatSeconds());
    }

    /** The page's inbox answers, so it knows its subscription works before it calls anyone. */
    public void hello(String room, String identity, String connection) {
        Connection self = touch(room, identity, connection);
        deliver(self.inbox, Map.of("type", "hello"));
    }

    /** The page is still there. 404 NOT_IN_CALL once it isn't (it left, was sent out, or went silent). */
    public void beat(String room, String identity, String connection) {
        touch(room, identity, connection);
    }

    /**
     * Passes an offer, answer or network candidate to another page in the same call, marked with who
     * sent it. 404 NOT_IN_CALL for a page that isn't there, 400 invalid_signal for one too big.
     */
    public void signal(String room, String identity, String connection, String to, Object signal, int size) {
        if (signal == null || size > MAX_SIGNAL_CHARS) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_signal");
        }
        Connection target;
        synchronized (this) {
            touch(room, identity, connection);
            target = rooms.get(room).connections.get(to);
            if (target == null || target.id.equals(connection)) {
                throw new CallException(HttpStatus.NOT_FOUND, "PEER_NOT_FOUND");
            }
        }
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "signal");
        frame.put("from", connection);
        frame.put("identity", identity);
        frame.put("signal", signal);
        deliver(target.inbox, frame);
    }

    /**
     * What the page sends, for the others to show: whether its microphone is muted, and the ids of its
     * camera and screen streams, so theirs can tell the two apart. Only those three keys are kept.
     */
    public void state(String room, String identity, String connection, Boolean muted, String camera, String screen) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("muted", Boolean.TRUE.equals(muted));
        state.put("camera", streamId(camera));
        state.put("screen", streamId(screen));
        List<String> others;
        synchronized (this) {
            Connection self = touch(room, identity, connection);
            self.state = java.util.Collections.unmodifiableMap(state);
            others = rooms.get(room).connections.values().stream().filter(c -> c != self).map(c -> c.inbox).toList();
        }
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "state");
        frame.put("connection", connection);
        frame.put("state", state);
        others.forEach(inbox -> deliver(inbox, frame));
    }

    /** The page left (Leave, or the tab closing). Leaving twice is fine. */
    public void leave(String room, String identity, String connection) {
        Connection gone;
        synchronized (this) {
            Room entry = rooms.get(room);
            Connection found = entry == null ? null : entry.connections.get(connection);
            if (found == null || !found.identity.equals(identity)) {
                return;
            }
            gone = entry.connections.remove(connection);
        }
        departed(room, gone);
    }

    /** How many people (not tabs) are connected to this room's mesh now. */
    synchronized int peopleIn(String room) {
        Room entry = rooms.get(room);
        return entry == null ? 0 : (int) entry.connections.values().stream().map(c -> c.identity).distinct().count();
    }

    // ---- Inside ----

    // The join goes through CallConnectionService; a refusal there sends the page out through kickConnection.
    private String refusalOf(String room, Connection joining) {
        String[] reason = new String[1];
        synchronized (this) {
            pendingKicks.put(joining.id, reason);
        }
        try {
            events.get().joined(room, joining.id, joining.identity);
        } catch (RuntimeException e) {
            logger.error("A join to call room {} could not be recorded", room, e);
            synchronized (this) {
                Room entry = rooms.get(room);
                if (entry != null) {
                    entry.connections.remove(joining.id);
                }
            }
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE");
        } finally {
            synchronized (this) {
                pendingKicks.remove(joining.id);
            }
        }
        return reason[0];
    }

    // A connection Spring sent out: its page hears why, the others see it go, and the call services hear it left.
    private void sentOut(String room, Connection out, String reason) {
        String[] pending;
        synchronized (this) {
            pending = pendingKicks.get(out.id);
        }
        if (pending != null) {
            pending[0] = reason; // still joining: the join's answer says why, and nobody saw it arrive
            return;
        }
        deliver(out.inbox, Map.of("type", "kicked", "reason", reason));
        departed(room, out);
    }

    private void departed(String room, Connection gone) {
        List<String> others;
        List<Connection> sharing = new ArrayList<>();
        synchronized (this) {
            Room entry = rooms.get(room);
            if (entry != null && !gone.shareOnly
                    && entry.connections.values().stream().noneMatch(c -> c.identity.equals(gone.identity) && !c.shareOnly)) {
                // Their last own connection left, so the screen they shared alongside it ends too.
                entry.connections.values().removeIf(c -> {
                    boolean theirs = c.identity.equals(gone.identity) && c.shareOnly;
                    if (theirs) {
                        sharing.add(c);
                    }
                    return theirs;
                });
            }
            others = entry == null ? List.of() : entry.connections.values().stream().map(c -> c.inbox).toList();
            if (entry != null && entry.connections.isEmpty()) {
                rooms.remove(room);
            }
        }
        Map<String, Object> frame = Map.of("type", "peer-left", "connection", gone.id);
        others.forEach(inbox -> deliver(inbox, frame));
        // Galène tells Spring of a leave after the fact, off the thread that caused it; so does this.
        scheduler.schedule(() -> report(() -> events.get().left(room, gone.id, gone.identity), room), Duration.ZERO);
        sharing.forEach(share -> {
            deliver(share.inbox, Map.of("type", "kicked", "reason", "LEFT"));
            departed(room, share);
        });
    }

    // The caller's own connection in this room, marked as heard from now; 404 NOT_IN_CALL otherwise.
    private synchronized Connection touch(String room, String identity, String connection) {
        Room entry = rooms.get(room);
        Connection self = entry == null || connection == null ? null : entry.connections.get(connection);
        if (self == null || !self.identity.equals(identity)) {
            throw new CallException(HttpStatus.NOT_FOUND, "NOT_IN_CALL");
        }
        self.lastSeen = clock.instant();
        return self;
    }

    // 403 ROOM_FULL when the call has no place left: each person takes one, and each share-only
    // connection one more. Someone already in it opening another tab always fits.
    private void checkRoomFor(String room, String identity, boolean shareOnly) {
        Room entry = rooms.get(room);
        if (entry == null) {
            return;
        }
        Set<String> people = new LinkedHashSet<>();
        long shares = 0;
        for (Connection c : entry.connections.values()) {
            if (c.shareOnly) {
                shares++;
            } else {
                people.add(c.identity);
            }
        }
        boolean needsPlace = shareOnly || !people.contains(identity);
        if (needsPlace && people.size() + shares >= Math.max(2, properties.getMesh().getMaxPeople())) {
            throw new CallException(HttpStatus.FORBIDDEN, "ROOM_FULL");
        }
    }

    // Looks for silent pages every heartbeat while anyone is in a mesh call.
    private void startSweeping() {
        if (!sweeping) {
            sweeping = true;
            scheduler.schedule(this::sweep, heartbeat());
        }
    }

    void sweep() {
        Instant cutoff = clock.instant().minus(heartbeat().multipliedBy(3));
        Map<String, List<Connection>> silent = new HashMap<>();
        synchronized (this) {
            for (Map.Entry<String, Room> room : rooms.entrySet()) {
                Iterator<Connection> each = room.getValue().connections.values().iterator();
                while (each.hasNext()) {
                    Connection c = each.next();
                    if (c.lastSeen.isBefore(cutoff)) {
                        each.remove();
                        silent.computeIfAbsent(room.getKey(), key -> new ArrayList<>()).add(c);
                    }
                }
            }
            sweeping = !rooms.isEmpty() || !silent.isEmpty();
        }
        silent.forEach((room, gone) -> gone.forEach(c -> {
            deliver(c.inbox, Map.of("type", "kicked", "reason", CallConnectionService.REJOIN));
            departed(room, c);
        }));
        synchronized (this) {
            if (sweeping) {
                scheduler.schedule(this::sweep, heartbeat());
            }
        }
    }

    private Duration heartbeat() {
        return Duration.ofSeconds(Math.max(2, properties.getMesh().getHeartbeatSeconds()));
    }

    private static Map<String, Object> peerView(Connection c) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("connection", c.id);
        view.put("identity", c.identity);
        view.put("state", c.state);
        view.put("shareOnly", c.shareOnly);
        return view;
    }

    private void deliver(String inbox, Object frame) {
        try {
            send.accept(TOPIC + inbox, frame);
        } catch (RuntimeException e) {
            logger.warn("A call message could not be sent: {}", e.getMessage());
        }
    }

    // A stream id as browsers make them (a UUID, maybe in braces); anything else is dropped.
    private static String streamId(String id) {
        return id != null && id.matches("[A-Za-z0-9{}_-]{1,64}") ? id : null;
    }

    private static String random(int bytes) {
        byte[] value = new byte[bytes];
        RANDOM.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private static void report(Runnable event, String room) {
        try {
            event.run();
        } catch (RuntimeException e) {
            logger.error("A change in call room {} could not be recorded", room, e);
        }
    }
}
