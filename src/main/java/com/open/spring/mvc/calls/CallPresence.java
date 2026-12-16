package com.open.spring.mvc.calls;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * Who is connected to each room right now, and who was removed from it, in memory (like
 * GroupChatPresenceService), filled from what Spring's connection to each room hears
 * (CallConnectionService). Galène names each connection (one browser tab) by its client id, and
 * one person can have two, so people are counted once by identity. It also remembers who each pass
 * Spring gave out was made for, since Galène names a person only by their identity, which can't be
 * turned back into a uid.
 * <p>
 * Passes that aren't a person's are kept apart and never counted: a room display (a classroom TV)
 * watches; a watcher (someone watching the room's shown screens through a watch pass) is listed by
 * the envelope's watchers; a service identity (the caption bot, a room device) is listed with its kind.
 * The room's screen subgroup (CallScreenGroup) has connections of its own: the presenters whose screen
 * is on the display, and what watches it.
 * <p>
 * The display list is kept here too, so a pick and the call ending can't cross: shared screens in the
 * order a moderator picked them, each with whether its presenter tapped Allow yet.
 */
@Component
public class CallPresence {

    /** One shared screen on a room's display, and whether its presenter allowed it yet. */
    public record Shown(String identity, boolean allowed) {
    }

    /** What a pick did: shown (allowed), asked (waits for Allow), refused (the display is full), or nobody connected by that identity. */
    public enum Show { SHOWN, ASKED, FULL, NOT_PRESENT }

    /** What a show-only did, and whose screens it took off the display. */
    public record ShowOnly(Show result, List<String> removed) {
    }

    /** A service identity's kind and label (CallServiceIdentityKind). */
    public record Service(String kind, String label) {
    }

    /** Someone watching a room's shown screens through a watch pass: its kind (lap-screen, booth), their name and roles. */
    public record Watcher(String kind, String name, Set<String> roles) {

        public Watcher {
            roles = roles == null ? Set.of() : Set.copyOf(roles);
        }
    }

    private final Map<String, Map<String, CallParticipant>> connections = new HashMap<>();
    private final Map<String, Set<String>> removedIdentities = new HashMap<>();
    private final Map<String, CallParticipant> passHolders = new HashMap<>();
    private final Map<String, Long> versions = new HashMap<>(); // goes up with every join and leave, never reset
    private final Set<String> displays = new HashSet<>(); // identities of room displays' passes
    private final Map<String, Service> services = new HashMap<>(); // identity -> kind of a service pass
    private final Map<String, Watcher> watchers = new HashMap<>(); // identity -> who watches with that pass
    // room -> connection -> identity, for connections that aren't a person's in the call's own group
    private final Map<String, Map<String, String>> observers = new HashMap<>();
    // room -> connection -> identity, in the room's screen subgroup (Galène only)
    private final Map<String, Map<String, String>> screens = new HashMap<>();
    // room -> identity -> allowed, in the order a moderator picked them
    private final Map<String, LinkedHashMap<String, Boolean>> shown = new HashMap<>();
    // room -> display identity -> when its feed last asked what to show (paired TVs, both media)
    private final Map<String, Map<String, Instant>> feedPolls = new HashMap<>();
    // room -> raised hands, in the order they went up
    private final Map<String, LinkedHashSet<String>> hands = new HashMap<>();

    public synchronized void joined(String room, String connection, CallParticipant participant) {
        connections.computeIfAbsent(room, key -> new LinkedHashMap<>()).put(connection, participant);
        changed(room);
    }

    /** True when the connection was counted; false for one Spring sent out on joining, or one already gone. */
    public synchronized boolean left(String room, String connection) {
        Map<String, CallParticipant> inRoom = connections.get(room);
        boolean counted = inRoom != null && inRoom.remove(connection) != null;
        if (counted) {
            changed(room);
        }
        return counted;
    }

    /** A number that goes up whenever someone joins or leaves the room, to tell later whether anyone did. */
    public synchronized long version(String room) {
        return versions.getOrDefault(room, 0L);
    }

    /** Everyone connected to the room, once each however many connections they have. */
    public synchronized Collection<CallParticipant> present(String room) {
        Map<String, CallParticipant> byIdentity = new LinkedHashMap<>();
        connections.getOrDefault(room, Map.of()).values()
                .forEach(participant -> byIdentity.putIfAbsent(participant.identity(), participant));
        return List.copyOf(byIdentity.values());
    }

    public synchronized boolean isPresent(String room, String identity) {
        return connections.getOrDefault(room, Map.of()).values().stream()
                .anyMatch(participant -> participant.identity().equals(identity));
    }

    /** The room's connections, connection id to person, to compare with Galène's list when Spring catches up. */
    public synchronized Map<String, CallParticipant> connections(String room) {
        return Map.copyOf(connections.getOrDefault(room, Map.of()));
    }

    public synchronized void markRemoved(String room, String identity) {
        removedIdentities.computeIfAbsent(room, key -> new HashSet<>()).add(identity);
    }

    public synchronized Set<String> removed(String room) {
        return Set.copyOf(removedIdentities.getOrDefault(room, Set.of()));
    }

    /** Spring gave this person a pass: remember whose identity it is and the roles the rules name. */
    public synchronized void rememberPass(CallParticipant participant) {
        passHolders.put(participant.identity(), participant);
    }

    /** Who the latest pass with this identity was made for, or null if Spring restarted since. */
    public synchronized CallParticipant holderOf(String identity) {
        return passHolders.get(identity);
    }

    /** The call ended: its connections, removals, display list and the passes that aren't people's end with it. */
    public synchronized void clear(String room) {
        connections.remove(room);
        removedIdentities.remove(room);
        shown.remove(room);
        observers.remove(room);
        screens.remove(room);
        hands.remove(room);
    }

    /**
     * Clears the room as clear does, but only while nobody is in it and nobody has joined or left
     * since version. It checks and clears in one step, so someone joining just then isn't wiped.
     */
    public synchronized boolean clearIfEmptySince(String room, long version) {
        if (!connections.getOrDefault(room, Map.of()).isEmpty() || version(room) != version) {
            return false;
        }
        clear(room);
        return true;
    }

    private void changed(String room) {
        versions.merge(room, 1L, Long::sum);
    }

    // ---- passes that aren't a person's ----

    /** Spring gave a room display (a classroom TV) a watch-only pass with this identity. */
    public synchronized void rememberDisplay(String identity) {
        displays.add(identity);
    }

    /** The display was unpaired: a pass with this identity gets nobody in any more. */
    public synchronized void forgetDisplay(String identity) {
        displays.remove(identity);
    }

    /** Whether this identity is a room display's: it watches the call without being a person in it. */
    public synchronized boolean isDisplay(String identity) {
        return displays.contains(identity);
    }

    /** Spring made this service identity (CallServiceIdentities). */
    public synchronized void rememberService(String identity, Service service) {
        services.put(identity, service);
    }

    public synchronized void forgetService(String identity) {
        services.remove(identity);
    }

    /** The service an identity belongs to, or null for a person's. */
    public synchronized Service serviceOf(String identity) {
        return services.get(identity);
    }

    /** Someone was given a watch pass with this identity (a lap screen, a booth). */
    public synchronized void rememberWatcher(String identity, Watcher watcher) {
        watchers.put(identity, watcher);
    }

    public synchronized void forgetWatcher(String identity) {
        watchers.remove(identity);
    }

    public synchronized Watcher watcherOf(String identity) {
        return watchers.get(identity);
    }

    /** Whether a pass with this identity isn't a person's: a display, a watcher or a service. */
    public synchronized boolean isDevice(String identity) {
        return displays.contains(identity) || watchers.containsKey(identity) || services.containsKey(identity);
    }

    /** A display, watcher or service connected to the call's own group. */
    public synchronized void observerJoined(String room, String connection, String identity) {
        observers.computeIfAbsent(room, key -> new LinkedHashMap<>()).put(connection, identity);
    }

    /** The identity of the observer connection that left, or null when it wasn't one. */
    public synchronized String observerLeft(String room, String connection) {
        Map<String, String> inRoom = observers.get(room);
        return inRoom == null ? null : inRoom.remove(connection);
    }

    public synchronized Map<String, String> observers(String room) {
        return Map.copyOf(observers.getOrDefault(room, Map.of()));
    }

    /** The service identities connected to the room or its screen subgroup, with their kinds. */
    public synchronized Map<String, Service> connectedServices(String room) {
        Map<String, Service> out = new LinkedHashMap<>();
        for (String identity : devicesIn(room)) {
            Service service = services.get(identity);
            if (service != null) {
                out.put(identity, service);
            }
        }
        return out;
    }

    /** The watchers connected to the room or its screen subgroup. */
    public synchronized Map<String, Watcher> connectedWatchers(String room) {
        Map<String, Watcher> out = new LinkedHashMap<>();
        for (String identity : devicesIn(room)) {
            Watcher watcher = watchers.get(identity);
            if (watcher != null) {
                out.put(identity, watcher);
            }
        }
        return out;
    }

    /** Whether a room display is connected to the room or its screen subgroup. */
    public synchronized boolean displayConnected(String room) {
        return devicesIn(room).stream().anyMatch(displays::contains);
    }

    private Set<String> devicesIn(String room) {
        Set<String> identities = new LinkedHashSet<>(observers.getOrDefault(room, Map.of()).values());
        identities.addAll(screens.getOrDefault(room, Map.of()).values());
        return identities;
    }

    /** Whether this identity is connected to the room: in its call, as an observer, or in its screen subgroup. */
    public synchronized boolean isConnected(String room, String identity) {
        return isPresent(room, identity) || devicesIn(room).contains(identity);
    }

    // ---- the screen subgroup ----

    public synchronized void screenJoined(String room, String connection, String identity) {
        screens.computeIfAbsent(room, key -> new LinkedHashMap<>()).put(connection, identity);
    }

    /** The identity of the screen-subgroup connection that left, or null when it was unknown. */
    public synchronized String screenLeft(String room, String connection) {
        Map<String, String> inRoom = screens.get(room);
        return inRoom == null ? null : inRoom.remove(connection);
    }

    /** The screen subgroup's connections, connection id to identity. */
    public synchronized Map<String, String> screenConnections(String room) {
        return Map.copyOf(screens.getOrDefault(room, Map.of()));
    }

    // ---- the display list ----

    /**
     * Adds this person's shared screen to the room's display: SHOWN when allowedNow, ASKED when they
     * must tap Allow first, FULL when max screens are already on it, NOT_PRESENT when they aren't
     * connected. A screen already on the list keeps its place, and its Allow. It checks and picks in one
     * step, so a pick that comes just as the call ends (clear) isn't kept for the room's next call.
     */
    public synchronized Show show(String room, String identity, boolean allowedNow, int max) {
        if (!isPresent(room, identity)) {
            return Show.NOT_PRESENT;
        }
        LinkedHashMap<String, Boolean> list = shown.computeIfAbsent(room, key -> new LinkedHashMap<>());
        Boolean allowed = list.get(identity);
        if (allowed == null) {
            if (list.size() >= Math.max(1, max)) {
                return Show.FULL;
            }
            list.put(identity, allowedNow);
            return allowedNow ? Show.SHOWN : Show.ASKED;
        }
        if (allowedNow && !allowed) {
            list.put(identity, true);
            return Show.SHOWN;
        }
        return allowed ? Show.SHOWN : Show.ASKED;
    }

    /** Puts only this person's screen on the display, as show does, and says whose screens it took off. */
    public synchronized ShowOnly showOnly(String room, String identity, boolean allowedNow) {
        if (!isPresent(room, identity)) {
            return new ShowOnly(Show.NOT_PRESENT, List.of());
        }
        LinkedHashMap<String, Boolean> list = shown.computeIfAbsent(room, key -> new LinkedHashMap<>());
        List<String> removed = new ArrayList<>();
        list.keySet().removeIf(other -> {
            boolean off = !other.equals(identity);
            if (off) {
                removed.add(other);
            }
            return off;
        });
        return new ShowOnly(show(room, identity, allowedNow, 1), List.copyOf(removed));
    }

    /** The presenter tapped Allow: true when they were on the list (asked or already allowed). */
    public synchronized boolean allow(String room, String identity) {
        LinkedHashMap<String, Boolean> list = shown.get(room);
        if (list == null || !list.containsKey(identity)) {
            return false;
        }
        list.put(identity, true);
        return true;
    }

    /** Takes this person's screen off the display, which also clears their Allow: true when it was on the list. */
    public synchronized boolean hide(String room, String identity) {
        LinkedHashMap<String, Boolean> list = shown.get(room);
        return list != null && list.remove(identity) != null;
    }

    /** Takes every screen off the display; the identities that were on it. */
    public synchronized List<String> hideAll(String room) {
        LinkedHashMap<String, Boolean> list = shown.remove(room);
        return list == null ? List.of() : List.copyOf(list.keySet());
    }

    /** The display list in order. */
    public synchronized List<Shown> shown(String room) {
        List<Shown> out = new ArrayList<>();
        shown.getOrDefault(room, new LinkedHashMap<>()).forEach((identity, allowed) -> out.add(new Shown(identity, allowed)));
        return out;
    }

    /** Whether this person's screen is on the display and they allowed it. */
    public synchronized boolean isOnDisplay(String room, String identity) {
        return Boolean.TRUE.equals(shown.getOrDefault(room, new LinkedHashMap<>()).get(identity));
    }

    // ---- raised hands ----

    /** True when the hand went up now; false when it was already up. */
    public synchronized boolean raiseHand(String room, String identity) {
        return hands.computeIfAbsent(room, key -> new LinkedHashSet<>()).add(identity);
    }

    /** True when the hand was up. */
    public synchronized boolean lowerHand(String room, String identity) {
        LinkedHashSet<String> raised = hands.get(room);
        return raised != null && raised.remove(identity);
    }

    /** Lowers every hand; the identities whose hands were up. */
    public synchronized List<String> lowerAllHands(String room) {
        LinkedHashSet<String> raised = hands.remove(room);
        return raised == null ? List.of() : List.copyOf(raised);
    }

    /** The raised hands, the first raised first. */
    public synchronized List<String> hands(String room) {
        return List.copyOf(hands.getOrDefault(room, new LinkedHashSet<>()));
    }

    // ---- paired TVs' feeds ----

    /** A paired TV's feed asked what to show in this room. */
    public synchronized void feedPolled(String room, String identity, Instant at) {
        feedPolls.computeIfAbsent(room, key -> new HashMap<>()).put(identity, at);
    }

    /** Whether a paired TV's feed asked about this room since then. */
    public synchronized boolean feedPolledSince(String room, Instant since) {
        Map<String, Instant> polls = feedPolls.get(room);
        if (polls == null) {
            return false;
        }
        polls.values().removeIf(at -> at.isBefore(since));
        return !polls.isEmpty();
    }

    /** The display stopped asking about the room (unpaired or moved). */
    public synchronized void forgetFeed(String identity) {
        feedPolls.values().forEach(polls -> polls.remove(identity));
    }
}
