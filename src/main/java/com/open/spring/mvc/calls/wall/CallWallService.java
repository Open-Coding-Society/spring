package com.open.spring.mvc.calls.wall;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallIdentity;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.calls.CallState;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.GaleneTokens;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

/**
 * The supervision wall. A teacher picks up to calls.wall.max-rooms live calls; each gets a watch pass on
 * the call's own group (it sends nothing) under an identity of the wall's own, remembered as a watcher of
 * kind "wall", so each room's envelope says who is watching from the wall and who is listening. Under
 * mesh there is no pass: the wall lists the live calls with their counts and a Join.
 */
@Service
public class CallWallService {

    /** POST /api/calls/wall/passes. */
    public record PassesRequest(List<Long> callIds) {
    }

    /** POST /api/calls/wall/listen; a null callId stops listening. */
    public record ListenRequest(Long callId) {
    }

    /** One tile of the wall: the call, whether it is live, how many are in it, and its pass. */
    public record Tile(long callId, String title, String contextType, boolean live, int count,
            CallTokenService.JoinToken pass) {
    }

    /** What /listen answers. */
    public record Listening(Long listening) {
    }

    static final String KIND = "wall";

    private final CallRoomService access;
    private final CallPresence presence;
    private final CallDirectory directory;
    private final CallsProperties properties;
    private final CallWallSettings settings;
    /** identity -> the room the wall listens to, for each wall that listens. */
    private final Map<String, String> listening = new ConcurrentHashMap<>();
    /** identity -> the rooms its passes were for. */
    private final Map<String, Set<String>> watched = new ConcurrentHashMap<>();

    public CallWallService(CallRoomService access, CallPresence presence,
            CallDirectory directory, CallsProperties properties, CallWallSettings settings) {
        this.access = access;
        this.presence = presence;
        this.directory = directory;
        this.properties = properties;
        this.settings = settings;
    }

    /**
     * A tile per call asked for, in that order. Staff only (403 NOT_STAFF); 400 WALL_FULL past
     * calls.wall.max-rooms, 409 WALL_NEEDS_GALENE under mesh.
     */
    public List<Tile> passes(Person person, PassesRequest body) {
        CallRoles.requireStaff(person);
        if (body == null || body.callIds() == null || body.callIds().isEmpty()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        if (body.callIds().size() > settings.getMaxRooms()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "WALL_FULL");
        }
        CallsProperties.Galene galene = properties.getGalene();
        if (properties.isMesh() || !galene.isConfigured()) {
            throw new CallException(HttpStatus.CONFLICT, "WALL_NEEDS_GALENE");
        }
        String identity = identityOf(person);
        presence.rememberWatcher(identity, new CallPresence.Watcher(KIND, person.getName(), CallRoles.rolesOf(person)));
        List<Tile> tiles = new ArrayList<>();
        for (Long callId : body.callIds()) {
            CallRoomEntity room = access.find(person, callId);
            String roomName = room.getRoomName();
            boolean live = room.getState() == CallState.LIVE;
            CallTokenService.JoinToken pass = null;
            if (live) {
                watched.computeIfAbsent(identity, key -> ConcurrentHashMap.newKeySet()).add(roomName);
                pass = new CallTokenService.JoinToken(galene.endpoint(), galene.groupOf(roomName),
                        GaleneTokens.pass(properties, identity, roomName, List.of()), properties.getTokenTtlSeconds(),
                        false, CallsProperties.GALENE, null);
            }
            tiles.add(new Tile(room.getId(), room.getTitle(), room.getContextType().name(), live,
                    presence.present(roomName).size(), pass));
        }
        return tiles;
    }

    /** Listen to one call (its sound on the wall), or to none. Staff only. */
    public Listening listen(Person person, ListenRequest body) {
        CallRoles.requireStaff(person);
        String identity = identityOf(person);
        String before = listening.remove(identity);
        Long callId = body == null ? null : body.callId();
        if (callId != null) {
            CallRoomEntity room = access.find(person, callId);
            listening.put(identity, room.getRoomName());
            directory.publish(room.getRoomName());
        }
        if (before != null) {
            directory.publish(before);
        }
        return new Listening(callId);
    }

    /** Leave the wall: its identity is forgotten, so its passes get nobody in again. */
    public void leave(Person person) {
        CallRoles.requireStaff(person);
        String identity = identityOf(person);
        listening.remove(identity);
        presence.forgetWatcher(identity);
        Set<String> rooms = watched.remove(identity);
        if (rooms != null) {
            rooms.forEach(directory::publish);
        }
    }

    /** The envelope's wall key: the names of the teachers watching from the wall and of those listening. */
    public Optional<Object> stateFor(CallRoomEntity room) {
        List<String> watching = new ArrayList<>();
        List<String> listeners = new ArrayList<>();
        presence.connectedWatchers(room.getRoomName()).forEach((identity, watcher) -> {
            if (KIND.equals(watcher.kind())) {
                watching.add(watcher.name() == null ? "" : watcher.name());
                if (room.getRoomName().equals(listening.get(identity))) {
                    listeners.add(watcher.name() == null ? "" : watcher.name());
                }
            }
        });
        if (watching.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("watching", watching);
        state.put("listening", listeners);
        return Optional.of(state);
    }

    /** The wall watchers connected to a room, as supervisors would be named. */
    Set<CallParticipant> watchersIn(String roomName) {
        Set<CallParticipant> out = new LinkedHashSet<>();
        presence.connectedWatchers(roomName).forEach((identity, watcher) -> {
            if (KIND.equals(watcher.kind())) {
                out.add(new CallParticipant(identity, null, watcher.roles()));
            }
        });
        return out;
    }

    private String identityOf(Person person) {
        return CallIdentity.ofKind(KIND, person.getUid(), properties.identityKey());
    }
}
