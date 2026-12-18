package com.open.spring.mvc.calls.code;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.sharing.CallSeats;
import com.open.spring.mvc.calls.video.CallVideoPresenters;
import com.open.spring.mvc.person.Person;

/**
 * Our site on the TV: the team's live site framed on the call's own room TV, one per call, gone when the call
 * ends. Moderators start it, the presenter on stage too, and students when calls.sites.students is on; the one
 * who started it or a moderator works the remote (Reload, Back to the start, a path on the same host, Stop).
 * Every link passes SiteRules (400 SITE_NOT_ALLOWED); with calls.sites.enabled off every request is 404 SITE_OFF.
 */
@Service
public class CallSites {

    /** PUT /api/calls/{id}/site: {url} to start (or show another), {action: reload|home}, or {path} on the same host. */
    public record SiteRequest(String url, String action, String path) {
    }

    /** The room state section site; by is the starter's identity, so pages know who may work the remote. */
    public record State(String url, String host, String startedBy, String by, long seq, String start, int loadSeconds) {
    }

    private final CallSeats seats;
    private final CallDirectory directory;
    private final CallVideoPresenters presenters;
    private final CallSiteSettings settings;
    private final Map<String, State> byRoom = new ConcurrentHashMap<>();

    public CallSites(CallSeats seats, CallDirectory directory, CallVideoPresenters presenters, CallSiteSettings settings) {
        this.seats = seats;
        this.directory = directory;
        this.presenters = presenters;
        this.settings = settings;
    }

    public State show(Person person, long callId, SiteRequest body) {
        CallSeats.Seat seat = seats.of(person, callId).requireInCall();
        requireOn();
        if (body == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        String room = seat.roomName();
        State current = byRoom.get(room);
        State next;
        if (body.url() != null) {
            if (!mayStart(seat)) {
                throw new CallException(HttpStatus.FORBIDDEN, "NOT_ALLOWED");
            }
            if (current != null) {
                requireRemote(seat, current);
            }
            SiteRules.Site site = SiteRules.require(body.url(), settings.hosts());
            next = new State(site.url(), site.host(), seat.role(), seat.identity(), seqAfter(current), site.url(),
                    settings.getLoadSeconds());
        } else if (current == null) {
            throw new CallException(HttpStatus.NOT_FOUND, "SITE_NOT_SHOWN");
        } else if ("reload".equals(body.action())) {
            requireRemote(seat, current);
            next = new State(current.url(), current.host(), current.startedBy(), current.by(), current.seq() + 1,
                    current.start(), current.loadSeconds());
        } else if ("home".equals(body.action())) {
            requireRemote(seat, current);
            next = new State(current.start(), current.host(), current.startedBy(), current.by(), current.seq() + 1,
                    current.start(), current.loadSeconds());
        } else if (body.path() != null && body.path().startsWith("/")) {
            requireRemote(seat, current);
            SiteRules.Site site = SiteRules.require(origin(current) + body.path(), settings.hosts());
            if (!site.host().equals(current.host())) {
                throw new CallException(HttpStatus.BAD_REQUEST, "SITE_NOT_ALLOWED");
            }
            next = new State(site.url(), current.host(), current.startedBy(), current.by(), current.seq() + 1,
                    current.start(), current.loadSeconds());
        } else {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        byRoom.put(room, next);
        directory.publish(room);
        return next;
    }

    /** DELETE /api/calls/{id}/site: the starter or a moderator stops it. */
    public void stop(Person person, long callId) {
        CallSeats.Seat seat = seats.of(person, callId).requireInCall();
        requireOn();
        State current = byRoom.get(seat.roomName());
        if (current == null) {
            return;
        }
        requireRemote(seat, current);
        byRoom.remove(seat.roomName());
        directory.publish(seat.roomName());
    }

    public Optional<State> stateFor(CallRoomEntity room) {
        return settings.isEnabled() ? Optional.ofNullable(byRoom.get(room.getRoomName())) : Optional.empty();
    }

    /** What this room's TV frames: the link, its host and who showed it as a role. No identity. */
    public Optional<Map<String, Object>> forTv(String roomName) {
        State state = settings.isEnabled() ? byRoom.get(roomName) : null;
        if (state == null) {
            return Optional.empty();
        }
        Map<String, Object> tv = new LinkedHashMap<>();
        tv.put("url", state.url());
        tv.put("host", state.host());
        tv.put("startedBy", state.startedBy());
        tv.put("seq", state.seq());
        tv.put("loadSeconds", state.loadSeconds());
        return Optional.of(tv);
    }

    @EventListener
    public void ended(CallEnded event) {
        byRoom.remove(event.room().getRoomName());
    }

    private boolean mayStart(CallSeats.Seat seat) {
        return seat.moderator() || presenters.isOnStage(seat.roomName(), seat.identity())
                || (settings.isStudents() && "student".equals(seat.role()));
    }

    private static void requireRemote(CallSeats.Seat seat, State current) {
        if (!seat.moderator() && !seat.identity().equals(current.by())) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ALLOWED");
        }
    }

    private void requireOn() {
        if (!settings.isEnabled()) {
            throw new CallException(HttpStatus.NOT_FOUND, "SITE_OFF");
        }
    }

    private static long seqAfter(State current) {
        return current == null ? 1 : current.seq() + 1;
    }

    private static String origin(State state) {
        int scheme = state.url().indexOf("://");
        return state.url().substring(0, scheme) + "://" + state.host();
    }
}
