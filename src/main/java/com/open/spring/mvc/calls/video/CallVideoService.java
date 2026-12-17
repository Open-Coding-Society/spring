package com.open.spring.mvc.calls.video;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallMedia;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.security.CallRateLimits;
import com.open.spring.mvc.calls.sharing.CallSeats;
import com.open.spring.mvc.person.Person;

/**
 * Play a video on the TV: one YouTube video per call, kept in memory and gone when the call ends. Spring
 * reads the pasted link itself (CallVideoLinks) and keeps only the video's id and start, never the link.
 * Every change is stamped with Spring's time and sent to the call on the relay's video channel (into the
 * room TV's screen subgroup too, under Galène), and a paired TV reads it from its feed; each screen runs
 * its own player and seeks to position + (now - stampedAt) while it plays.
 */
@Service
public class CallVideoService {

    /** PUT /api/calls/{id}/video. */
    public record LinkRequest(String link) {
    }

    /**
     * POST /api/calls/{id}/video/state: the remote's play or pause, where it is, the TV's volume (0 to 100)
     * and, optionally, YouTube's captions on the TV (left out: unchanged).
     */
    public record StateRequest(Boolean playing, Double position, Integer volume, Boolean captions) {
    }

    /** What the call pages and the TV read. startedBy is a role ("teacher", "mentor" or "student"), never a name. */
    public record View(String videoId, int start, boolean playing, double position, int volume, boolean captions,
            String stampedAt, String startedBy, String sender) {
    }

    /** The channel the call pages hear video changes on (CallRelay.on('video')). */
    public static final String CHANNEL = "video";
    static final int BURST = 2;

    private final CallSeats seats;
    private final CallMedia media;
    private final CallRateLimits limits;
    private final CallVideoSettings settings;
    private final CallVideoPresenters presenters;
    private final Clock clock;
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, View> playing = new ConcurrentHashMap<>();

    @Autowired
    public CallVideoService(CallSeats seats, CallMedia media, CallRateLimits limits, CallVideoSettings settings,
            CallVideoRate rate, CallVideoPresenters presenters) {
        this(seats, media, limits, settings, presenters, Clock.systemUTC());
        settings.setPerSecond(rate.getVideoPerSecond());
    }

    public CallVideoService(CallSeats seats, CallMedia media, CallRateLimits limits, CallVideoSettings settings,
            CallVideoPresenters presenters, Clock clock) {
        this.seats = seats;
        this.media = media;
        this.limits = limits;
        this.settings = settings;
        this.presenters = presenters;
        this.clock = clock;
    }

    /**
     * Starts a video, paused at its start, for everyone in the call. Moderators may; others only with
     * calls.video.students, and only while they are on stage. 400 VIDEO_LINK_NOT_ALLOWED for any other
     * link, 403 NOT_IN_CALL, NOT_ALLOWED or NOT_PRESENTER (a student who isn't on stage now).
     */
    public View start(Person person, long callId, LinkRequest body) {
        requireOn();
        CallSeats.Seat seat = seats.of(person, callId).requireInCall();
        if (!seat.moderator() && !settings.isStudents()) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ALLOWED");
        }
        if (!seat.moderator() && !presenters.isOnStage(seat.roomName(), seat.identity())) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_PRESENTER");
        }
        CallVideoLinks.Video video = CallVideoLinks.parse(body == null ? null : body.link())
                .orElseThrow(() -> new CallException(HttpStatus.BAD_REQUEST, "VIDEO_LINK_NOT_ALLOWED"));
        take("video-start|", seat);
        View view = new View(video.id(), video.start(), false, video.start(), 100, false, clock.instant().toString(),
                seat.role(), seat.identity());
        playing.put(seat.roomName(), view);
        deliver(seat, view);
        return view;
    }

    /**
     * The remote: play or pause, the position it is at (seconds) and the TV's volume. Only the person who
     * started the video or a moderator; 409 NO_VIDEO, 400 invalid_body, 429 SLOW_DOWN past
     * calls.relay.video-per-second.
     */
    public View remote(Person person, long callId, StateRequest body) {
        requireOn();
        CallSeats.Seat seat = seats.of(person, callId).requireInCall();
        View current = playing.get(seat.roomName());
        if (current == null) {
            throw new CallException(HttpStatus.CONFLICT, "NO_VIDEO");
        }
        if (!seat.moderator() && !seat.identity().equals(current.sender())) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ALLOWED");
        }
        if (body == null || body.playing() == null || body.position() == null || body.volume() == null
                || !Double.isFinite(body.position()) || body.position() < 0 || body.position() > 86_400
                || body.volume() < 0 || body.volume() > 100) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        take("video|", seat);
        boolean captions = body.captions() == null ? current.captions() : body.captions();
        View view = new View(current.videoId(), current.start(), body.playing(), body.position(), body.volume(),
                captions, clock.instant().toString(), current.startedBy(), current.sender());
        playing.put(seat.roomName(), view);
        deliver(seat, view);
        return view;
    }

    /** What is playing in this call, for anyone who may join it. */
    public Optional<View> current(Person person, long callId) {
        requireOn();
        return Optional.ofNullable(playing.get(seats.of(person, callId).roomName()));
    }

    /** Stop: the video leaves every screen. The person who started it or a moderator. */
    public void stop(Person person, long callId) {
        requireOn();
        CallSeats.Seat seat = seats.of(person, callId).requireInCall();
        View current = playing.get(seat.roomName());
        if (current == null) {
            return;
        }
        if (!seat.moderator() && !seat.identity().equals(current.sender())) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ALLOWED");
        }
        playing.remove(seat.roomName());
        deliver(seat, Map.of("stopped", true));
    }

    /** What a paired TV shows: the video, with who started it as a role and no one's identity. */
    public Optional<Map<String, Object>> forTv(String roomName) {
        View view = settings.isEnabled() ? playing.get(roomName) : null;
        if (view == null) {
            return Optional.empty();
        }
        Map<String, Object> fed = new LinkedHashMap<>();
        fed.put("videoId", view.videoId());
        fed.put("playing", view.playing());
        fed.put("position", view.position());
        fed.put("volume", view.volume());
        fed.put("captions", view.captions());
        fed.put("stampedAt", view.stampedAt());
        fed.put("startedBy", view.startedBy());
        return Optional.of(fed);
    }

    /** A call that ends takes its video with it. */
    @EventListener
    public void ended(CallEnded event) {
        playing.remove(event.room().getRoomName());
    }

    private void requireOn() {
        if (!settings.isEnabled()) {
            throw new CallException(HttpStatus.NOT_FOUND, "VIDEO_OFF");
        }
    }

    // Starting a video and working the remote are counted apart, each at calls.relay.video-per-second.
    private void take(String what, CallSeats.Seat seat) {
        Duration interval = Duration.ofMillis(1000L / Math.max(1, settings.getPerSecond()));
        Duration wait = limits.take(what + seat.identity(), interval, BURST);
        if (!wait.isZero()) {
            throw new CallException(HttpStatus.TOO_MANY_REQUESTS, "SLOW_DOWN", CallRateLimits.retryAfterSeconds(wait));
        }
    }

    private void deliver(CallSeats.Seat seat, Object data) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("channel", CHANNEL);
        message.put("from", seat.identity());
        message.put("data", json.valueToTree(data));
        message.put("sentAt", clock.instant().toString());
        if (!media.relay(seat.roomName(), message, null, true)) {
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE");
        }
    }
}
