package com.open.spring.mvc.calls;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.kit.CallKit;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;

/**
 * The room envelope: what Spring hands every page in a call, as one versioned map, through what
 * carries the video (Galène's group data, which only its operator, Spring, can set; or MeshRelay's
 * people and room frames). Galène itself names a person only by identity, so pages read names and
 * labels from here and never from what a browser says about itself. Uids stay in Spring.
 * <pre>
 * {v: 1, seq, serverTime,
 *  people:   {identity: {name, roles, paused, onDisplay, supervisor, service, shareOnly}},
 *  hands:    [identity, ...],                                   (raised, in order)
 *  watchers: {counts: {students, guests}, named: [{name, role}]},
 *  display:  {shown: [{identity, name, allowed}], max, consent, asking: [identity], destinations: [...]},
 *  section:  ...}                                               (one key per CallRoomStateSection)
 * </pre>
 * People a moderator paused stay listed while they wait in the lobby, so a moderator can resume or
 * remove them. A display or watcher is never a person; a service identity is listed with its kind.
 * onDisplay is true only once the person allowed their screen on the display. Watchers who are students
 * or guests are counted, never named: their names would reach nobody else in the call. The envelope is at
 * most MAX_BYTES of JSON: sections go first (the largest first), then the watchers' names; people never do.
 */
@Component
public class CallDirectory {

    public static final int VERSION = 1;
    public static final int MAX_BYTES = 16 * 1024;
    /** The envelope's own keys, which no section may take. */
    public static final Set<String> CORE_KEYS = Set.of("v", "seq", "serverTime", "people", "hands", "watchers", "display");

    private static final Logger logger = LoggerFactory.getLogger(CallDirectory.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final CallPresence presence;
    private final CallSupervisor supervisor;
    private final CallMedia moderators;
    private final PersonJpaRepository people;
    private final CallPolicySettings policy;
    private final CallsProperties properties;
    private final CallRules rules;
    private final CallKit kit;
    private final CallRoomJpaRepository rooms;
    private final Clock clock;
    private final Map<String, Sends> sends = new ConcurrentHashMap<>();

    @Autowired
    public CallDirectory(CallPresence presence, CallSupervisor supervisor, CallMedia moderators,
            PersonJpaRepository people, CallPolicySettings policy, CallsProperties properties, CallRules rules,
            CallKit kit, CallRoomJpaRepository rooms) {
        this(presence, supervisor, moderators, people, policy, properties, rules, kit, rooms, Clock.systemUTC());
    }

    public CallDirectory(CallPresence presence, CallSupervisor supervisor, CallMedia moderators,
            PersonJpaRepository people, CallPolicySettings policy, CallsProperties properties, CallRules rules,
            CallKit kit, CallRoomJpaRepository rooms, Clock clock) {
        this.presence = presence;
        this.supervisor = supervisor;
        this.moderators = moderators;
        this.people = people;
        this.policy = policy;
        this.properties = properties;
        this.rules = rules;
        this.kit = kit;
        this.rooms = rooms;
        this.clock = clock;
    }

    /**
     * Sends the room's envelope to every page in it. Spring not being in the room is fine: it sends the
     * envelope when it joins. Galène's events and moderators' requests build envelopes on different
     * threads, and a slow one could go out after a newer one, so each takes a number (its seq) before it
     * reads anything, and one numbered before one already sent is dropped: that one read newer state.
     */
    public void publish(String room) {
        Sends order = sends.computeIfAbsent(room, key -> new Sends());
        long number = order.taken.incrementAndGet();
        Map<String, Object> envelope = envelope(room, number);
        synchronized (order) {
            if (number < order.sent) {
                return;
            }
            order.sent = number;
            moderators.publish(room, envelope);
        }
    }

    /** The room's envelope as it is now, with the seq of the last one sent; the mesh join and tests read it. */
    public Map<String, Object> current(String room) {
        Sends order = sends.computeIfAbsent(room, key -> new Sends());
        return envelope(room, order.taken.get());
    }

    private Map<String, Object> envelope(String room, long seq) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("v", VERSION);
        envelope.put("seq", seq);
        envelope.put("serverTime", clock.instant().toString());
        envelope.put("people", people(room));
        envelope.put("hands", presence.hands(room));
        envelope.put("watchers", watchers(room));
        envelope.put("display", display(room, true));
        Map<String, Integer> sizes = new LinkedHashMap<>();
        Optional<CallRoomEntity> entity = rooms.findByRoomName(room);
        if (entity.isPresent()) {
            for (CallRoomStateSection section : kit.sections()) {
                addSection(envelope, sizes, section, entity.get());
            }
        }
        return capped(envelope, sizes);
    }

    // ---- people ----

    private Map<String, Object> people(String room) {
        Map<String, Object> list = new LinkedHashMap<>();
        Set<String> sharing = new HashSet<>(moderators.shareOnly(room));
        presence.screenConnections(room).values().forEach(identity -> {
            if (presence.isPresent(room, identity)) {
                sharing.add(identity); // under Galène, a presenter's own connection into the screen subgroup
            }
        });
        presence.present(room).forEach(participant ->
                list.put(participant.identity(), entry(room, participant, false, sharing)));
        supervisor.held(room).forEach(participant ->
                list.put(participant.identity(), entry(room, participant, true, sharing)));
        presence.connectedServices(room).forEach((identity, service) -> list.putIfAbsent(identity, serviceEntry(service)));
        return list;
    }

    private Map<String, Object> entry(String room, CallParticipant participant, boolean paused, Set<String> sharing) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", nameOf(room, participant));
        entry.put("roles", CallPolicy.namedRoles(policy, participant.roles()));
        entry.put("paused", paused);
        entry.put("onDisplay", presence.isOnDisplay(room, participant.identity()));
        entry.put("supervisor", CallPolicy.isSupervisor(policy, participant));
        entry.put("service", null);
        entry.put("shareOnly", sharing.contains(participant.identity()));
        return entry;
    }

    private static Map<String, Object> serviceEntry(CallPresence.Service service) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", service.label());
        entry.put("roles", List.of());
        entry.put("paused", false);
        entry.put("onDisplay", false);
        entry.put("supervisor", false);
        entry.put("service", service.kind());
        entry.put("shareOnly", false);
        return entry;
    }

    // ---- watchers and the display ----

    private Map<String, Object> watchers(String room) {
        int students = 0;
        int guests = 0;
        List<Map<String, Object>> named = new ArrayList<>();
        for (CallPresence.Watcher watcher : presence.connectedWatchers(room).values()) {
            if (watcher.roles().contains(CallRoles.GUEST)) {
                guests++;
            } else if (CallRoles.isMinor(watcher.roles())) {
                students++;
            } else {
                List<String> roles = CallPolicy.namedRoles(policy, watcher.roles());
                Map<String, Object> adult = new LinkedHashMap<>();
                adult.put("name", watcher.name() == null ? "" : watcher.name());
                adult.put("role", roles.isEmpty() ? "" : roles.get(0));
                named.add(adult);
            }
        }
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("students", students);
        counts.put("guests", guests);
        Map<String, Object> watchers = new LinkedHashMap<>();
        watchers.put("counts", counts);
        watchers.put("named", named);
        return watchers;
    }

    /**
     * The room display's state: who is shown, the most it shows, how students are asked, who is being
     * asked, and where the shown screens go. A paired TV's feed asks withNames only while a supervisor is
     * in the call; without them every name is null, since a TV on a classroom wall is seen by the room.
     */
    public Map<String, Object> display(String room, boolean withNames) {
        Map<String, CallParticipant> present = new LinkedHashMap<>();
        if (withNames) {
            presence.present(room).forEach(participant -> present.put(participant.identity(), participant));
        }
        List<Map<String, Object>> shown = new ArrayList<>();
        List<String> asking = new ArrayList<>();
        for (CallPresence.Shown screen : presence.shown(room)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("identity", screen.identity());
            // only the shown few are looked up: a TV asks every few seconds
            CallParticipant who = present.get(screen.identity());
            item.put("name", withNames ? (who == null ? "" : nameOf(room, who)) : null);
            item.put("allowed", screen.allowed());
            shown.add(item);
            if (!screen.allowed()) {
                asking.add(screen.identity());
            }
        }
        Map<String, Object> display = new LinkedHashMap<>();
        display.put("shown", shown);
        display.put("max", properties.getDisplay().getMaxShown());
        display.put("consent", properties.getDisplay().getConsent().name());
        display.put("asking", asking);
        display.put("destinations", destinations(room));
        return display;
    }

    /** Every place the shown screens go: the room TV (a display connected, or a paired TV's feed asking), and each watcher kind. */
    private List<String> destinations(String room) {
        Set<String> places = new LinkedHashSet<>();
        Duration recent = Duration.ofSeconds(3L * Math.max(1, properties.getFeed().getMinPollSeconds()));
        if (presence.displayConnected(room) || presence.feedPolledSince(room, clock.instant().minus(recent))) {
            places.add("room-tv");
        }
        presence.connectedWatchers(room).values().forEach(watcher -> places.add(watcher.kind()));
        return List.copyOf(places);
    }

    // ---- sections and the size cap ----

    private void addSection(Map<String, Object> envelope, Map<String, Integer> sizes, CallRoomStateSection section,
            CallRoomEntity room) {
        String name = section.name();
        if (name == null || CORE_KEYS.contains(name) || envelope.containsKey(name)) {
            logger.warn("A call room section named {} is left out: that key is taken", name);
            return;
        }
        Optional<Object> state;
        try {
            state = section.stateFor(room);
        } catch (RuntimeException e) {
            logger.warn("Call room section {} failed for room {}: {}", name, room.getId(), e.getMessage());
            return;
        }
        if (state == null || state.isEmpty()) {
            return;
        }
        int size = sizeOf(state.get());
        if (size < 0 || size > section.maxBytes()) {
            logger.warn("Call room section {} is left out of room {}: {} bytes, more than its {}", name, room.getId(),
                    size, section.maxBytes());
            return;
        }
        envelope.put(name, state.get());
        sizes.put(name, size);
    }

    // Sections go first, the largest first, then the watchers' names; people are always sent.
    private Map<String, Object> capped(Map<String, Object> envelope, Map<String, Integer> sizes) {
        if (sizeOf(envelope) <= MAX_BYTES) {
            return envelope;
        }
        List<String> largestFirst = sizes.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()))
                .map(Map.Entry::getKey).toList();
        for (String name : largestFirst) {
            envelope.remove(name);
            logger.warn("Section {} is left out of a call room envelope to keep it under {} bytes", name, MAX_BYTES);
            if (sizeOf(envelope) <= MAX_BYTES) {
                return envelope;
            }
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> watchers = (Map<String, Object>) envelope.get("watchers");
        watchers.put("named", List.of());
        return envelope;
    }

    static int sizeOf(Object value) {
        try {
            return JSON.writeValueAsString(value).getBytes(StandardCharsets.UTF_8).length;
        } catch (JsonProcessingException e) {
            return -1;
        }
    }

    // A person by their account; someone with none (a guest speaker) by the feature that let them in.
    private String nameOf(String room, CallParticipant participant) {
        if (participant.uid() != null) {
            return nameOf(participant.uid());
        }
        return kit.participantNames().stream()
                .map(names -> names.nameOf(room, participant.identity()))
                .flatMap(Optional::stream)
                .findFirst()
                .orElse("");
    }

    private String nameOf(String uid) {
        Person person = uid == null ? null : people.findByUid(uid);
        return person == null || person.getName() == null ? "" : person.getName();
    }

    /** One room's envelopes: the last number one took, and the number of the newest one sent. */
    private static final class Sends {
        private final AtomicLong taken = new AtomicLong();
        private long sent; // guarded by this
    }
}
