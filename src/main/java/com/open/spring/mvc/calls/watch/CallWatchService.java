package com.open.spring.mvc.calls.watch;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallIdentity;
import com.open.spring.mvc.calls.CallMedia;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.calls.CallRules;
import com.open.spring.mvc.calls.CallScreenGroup;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.CallSupervisor;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.lifecycle.CallLeft;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

/**
 * Every laptop is the screen: the room TV's shown screens on the class's own laptops. A moderator opens
 * and closes the lap screen from the call; a watcher gets a watch-only pass into the room's screen
 * subgroup (<group>/screen, no permissions), so it sees only screens their presenters allowed and never
 * a camera or a microphone. Staff may watch at any time; a mentor only while a teacher is in the call;
 * students only when calls.watch.students-allowed is on and the lap screen is open. Galène only: a mesh
 * call has no screen subgroup (503 MEDIA_UNAVAILABLE). At most calls.watch.max-per-room watchers.
 */
@Service
public class CallWatchService {

    /** The watcher kind the room's envelope lists in display.destinations while laptops watch. */
    public static final String KIND = "lap-screen";
    static final String CLOSED = "WATCH_CLOSED";

    private final CallRoomService rooms;
    private final CallTokenService tokens;
    private final CallPresence presence;
    private final CallDirectory directory;
    private final CallMedia media;
    private final CallRules rules;
    private final CallsProperties properties;
    private final CallPolicySettings policy;
    private final CallWatchProperties watch;
    private final CallLapRooms lap;
    // Which room each laptop's pass is for, so a pass works only there (CallLapPassGuard).
    private final Map<String, String> passRooms = new ConcurrentHashMap<>();

    public CallWatchService(CallRoomService rooms, CallTokenService tokens, CallPresence presence, CallDirectory directory,
            CallMedia media, CallRules rules, CallsProperties properties, CallPolicySettings policy, CallWatchProperties watch,
            CallLapRooms lap) {
        this.rooms = rooms;
        this.tokens = tokens;
        this.presence = presence;
        this.directory = directory;
        this.media = media;
        this.rules = rules;
        this.properties = properties;
        this.policy = policy;
        this.watch = watch;
        this.lap = lap;
    }

    /** A moderator opens the lap screen: students may now watch, when the school allows it. */
    public void open(Person moderator, long callId) {
        CallRoomEntity room = moderated(moderator, callId);
        requireGalene();
        lap.open(room.getRoomName());
        directory.publish(room.getRoomName());
    }

    /** A moderator closes it: every student's laptop leaves the screen subgroup at once. */
    public void close(Person moderator, long callId) {
        CallRoomEntity room = moderated(moderator, callId);
        String roomName = room.getRoomName();
        lap.close(roomName);
        presence.connectedWatchers(roomName).forEach((identity, watcher) -> {
            if (KIND.equals(watcher.kind()) && !CallRoles.isStaff(watcher.roles()) && !watcher.roles().contains(CallRoles.MENTOR)) {
                media.kick(CallScreenGroup.of(roomName), identity, CLOSED);
                forget(identity);
            }
        });
        directory.publish(roomName);
    }

    /** A watch-only pass into the room's screen subgroup for this person's laptop. */
    public CallTokenService.JoinToken watch(Person person, long callId) {
        CallRoomEntity room = rooms.find(person, callId);
        String roomName = room.getRoomName();
        requireGalene();
        boolean minor = CallRoles.isMinor(person);
        if (CallRoles.isMentor(person)) {
            // a mentor never sees a students' call without a teacher in it
            if (!rules.hasSupervisor(roomName)) {
                throw new CallException(HttpStatus.FORBIDDEN, "WAITING_FOR_SUPERVISOR");
            }
        } else if (!CallRoles.isStaff(person)) {
            if (!watch.isStudentsAllowed()) {
                throw new CallException(HttpStatus.FORBIDDEN, "WATCH_STAFF_ONLY");
            }
            if (!lap.isOpen(roomName)) {
                throw new CallException(HttpStatus.CONFLICT, CLOSED);
            }
        }
        String identity = CallIdentity.ofKind(KIND, person.getUid(), properties.identityKey());
        Map<String, CallPresence.Watcher> watching = presence.connectedWatchers(roomName);
        long laps = watching.values().stream().filter(watcher -> KIND.equals(watcher.kind())).count();
        if (!watching.containsKey(identity) && laps >= watch.getMaxPerRoom()) {
            throw new CallException(HttpStatus.CONFLICT, "WATCH_FULL");
        }
        Set<String> roles = person.getRoles() == null ? Set.of() : Set.copyOf(person.getRoles());
        presence.rememberWatcher(identity, new CallPresence.Watcher(KIND, minor ? null : person.getName(), roles));
        passRooms.put(identity, roomName);
        return tokens.screenPass(roomName, identity, List.of());
    }

    /**
     * Whether a laptop's pass may arrive in this room's screen subgroup now: only in the room it was for,
     * a student's only while the lap screen is open, a mentor's only while a teacher is connected. A pass
     * this service never gave is for the other guards.
     */
    public boolean admits(String identity, String roomName) {
        String passRoom = passRooms.get(identity);
        if (passRoom == null) {
            return true;
        }
        CallPresence.Watcher watcher = presence.watcherOf(identity);
        if (!passRoom.equals(roomName) || watcher == null) {
            return false;
        }
        if (watcher.roles().contains(CallRoles.MENTOR)) {
            return rules.hasSupervisor(roomName);
        }
        return CallRoles.isStaff(watcher.roles()) || (watch.isStudentsAllowed() && lap.isOpen(roomName));
    }

    /** The last teacher left: a mentor's laptop stops watching the students' screens at once. */
    @EventListener
    public void someoneLeft(CallLeft left) {
        if (left.supervisorsLeft() > 0) {
            return;
        }
        String roomName = left.room().getRoomName();
        presence.connectedWatchers(roomName).forEach((identity, watcher) -> {
            if (KIND.equals(watcher.kind()) && watcher.roles().contains(CallRoles.MENTOR)) {
                media.kick(CallScreenGroup.of(roomName), identity, CallSupervisor.WAITING_FOR_SUPERVISOR);
                forget(identity);
            }
        });
    }

    /** Whether the room's lap screen is open, and how many laptops watch: the room's "lap" section. */
    public Map<String, Object> state(String roomName) {
        long watching = presence.connectedWatchers(roomName).values().stream().filter(watcher -> KIND.equals(watcher.kind())).count();
        return Map.of("open", lap.isOpen(roomName), "watching", watching);
    }

    // The pass's room stays known, so a pass it still holds is refused rather than left to the other guards.
    private void forget(String identity) {
        presence.forgetWatcher(identity);
    }

    /** The call ended: its laptops' passes are done. */
    @EventListener
    public void ended(CallEnded ended) {
        String roomName = ended.room().getRoomName();
        passRooms.entrySet().removeIf(pass -> {
            boolean done = pass.getValue().equals(roomName);
            if (done) {
                presence.forgetWatcher(pass.getKey());
            }
            return done;
        });
    }

    private CallRoomEntity moderated(Person person, long callId) {
        if (policy.getModeratorRoles().stream().noneMatch(person::hasRole)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_MODERATOR");
        }
        return rooms.find(person, callId);
    }

    private void requireGalene() {
        if (properties.isMesh() || !properties.getGalene().isConfigured()) {
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE");
        }
    }
}
