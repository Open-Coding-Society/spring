package com.open.spring.mvc.calls.pairing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRules;
import com.open.spring.mvc.calls.CallState;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;
import com.open.spring.mvc.calls.kit.CallKit;
import com.open.spring.mvc.calls.security.CallRateLimits;
import com.open.spring.mvc.calls.settings.CallSettingsService;

/**
 * POST /api/calls/displays/feed, what a paired TV asks every calls.feed.min-poll-seconds (plus up to half
 * a second of jitter): the time, the switches, its screen and room, the room display's state and each
 * feature's section (CallDisplayFeedSection), and pollAgainAt when a synced beat is about to start. A TV on
 * a classroom wall is seen by the whole room, so no student's name is in the feed unless a supervisor is in
 * the call. The TV's report (showing, starting or idle; sound blocked; its page's version) is kept for its
 * teacher's list. Works the same on Galène and mesh: the feed is plain HTTP.
 */
@Service
public class CallDisplayFeedService {

    /** What a TV reports each time it asks. */
    public record FeedReport(String status, Boolean soundBlocked, String version) {}

    static final Set<String> STATUSES = Set.of("showing", "starting", "idle");
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9._-]{1,40}");
    private static final Logger logger = LoggerFactory.getLogger(CallDisplayFeedService.class);
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    private final CallDisplayClaimService claims;
    private final CallPresence presence;
    private final CallDirectory directory;
    private final CallRules rules;
    private final CallKit kit;
    private final CallSettingsService settings;
    private final SyncedBeats beats;
    private final CallDisplayScreens screens;
    private final CallDisplayPolls polls;
    private final CallsProperties properties;
    private final Clock clock;

    @Autowired
    public CallDisplayFeedService(CallDisplayClaimService claims, CallPresence presence,
            CallDirectory directory, CallRules rules, CallKit kit, CallSettingsService settings, SyncedBeats beats,
            CallDisplayScreens screens, CallDisplayPolls polls, CallsProperties properties) {
        this(claims, presence, directory, rules, kit, settings, beats, screens, polls, properties,
                Clock.systemUTC());
    }

    public CallDisplayFeedService(CallDisplayClaimService claims, CallPresence presence,
            CallDirectory directory, CallRules rules, CallKit kit, CallSettingsService settings, SyncedBeats beats,
            CallDisplayScreens screens, CallDisplayPolls polls, CallsProperties properties, Clock clock) {
        this.claims = claims;
        this.presence = presence;
        this.directory = directory;
        this.rules = rules;
        this.kit = kit;
        this.settings = settings;
        this.beats = beats;
        this.screens = screens;
        this.polls = polls;
        this.properties = properties;
        this.clock = clock;
    }

    public Map<String, Object> feed(String key, FeedReport report) {
        claims.requirePairing();
        CallDisplayClaimEntity claim = claims.usable(key).orElseThrow(CallDisplayPassService::unpaired);
        requireReadable(report);
        Instant now = clock.instant();
        if (claim.isWaiting(now)) {
            throw new CallException(HttpStatus.CONFLICT, "NOT_PAIRED_YET");
        }
        Duration wait = polls.feed(claim.getId(), now);
        if (!wait.isZero()) {
            throw new CallException(HttpStatus.TOO_MANY_REQUESTS, "SLOW_DOWN", CallRateLimits.retryAfterSeconds(wait));
        }
        screens.record(claim.getId(), new CallDisplayScreens.Status(report.status(),
                Boolean.TRUE.equals(report.soundBlocked()), report.version(), now));
        CallRoomEntity room = claims.roomOf(claim).orElseThrow(CallDisplayPassService::unpaired);
        String roomName = room.getRoomName();
        tellTheRoomTheTvIsOn(roomName, claims.identityOf(claim), now);
        boolean supervisorPresent = rules.hasSupervisor(roomName);

        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("serverTime", now);
        answer.put("features", settings.forEveryone().features());
        answer.put("screen", CallDisplayPassService.screenOf(claim, room));
        answer.put("room", new CallDisplayPassService.RoomView(room.getId(), room.getTitle(), room.getContextType().name(),
                room.getState() == CallState.LIVE, properties.mediaName()));
        answer.put("display", directory.display(roomName, supervisorPresent));
        answer.put("sections", sections(room, now, supervisorPresent));
        Optional<Instant> again = beats.pollAgainAt(roomName, now);
        again.ifPresent(at -> polls.expectExtra(claim.getId(), at));
        answer.put("pollAgainAt", again.orElse(null));
        return answer;
    }

    // The first feed poll in a while puts "room-tv" among the display's destinations: the room's pages hear of it.
    private void tellTheRoomTheTvIsOn(String roomName, String identity, Instant now) {
        Duration recent = Duration.ofSeconds(3L * Math.max(1, properties.getFeed().getMinPollSeconds()));
        boolean alreadyOn = presence.displayConnected(roomName) || presence.feedPolledSince(roomName, now.minus(recent));
        presence.feedPolled(roomName, identity, now);
        if (!alreadyOn) {
            directory.publish(roomName);
        }
    }

    private Map<String, Object> sections(CallRoomEntity room, Instant now, boolean supervisorPresent) {
        Map<String, Object> sections = new LinkedHashMap<>();
        for (CallDisplayFeedSection section : kit.feedSections()) {
            String name = section.name();
            if (name == null || name.isBlank() || sections.containsKey(name)) {
                logger.warn("A TV feed section named {} is left out: that key is taken", name);
                continue;
            }
            Optional<Object> value;
            try {
                value = section.feedFor(room, now, supervisorPresent);
            } catch (RuntimeException e) {
                logger.warn("TV feed section {} failed for room {}: {}", name, room.getId(), e.getMessage());
                continue;
            }
            if (value == null || value.isEmpty()) {
                continue;
            }
            int size = sizeOf(value.get());
            if (size < 0 || size > section.maxFeedBytes()) {
                logger.warn("TV feed section {} is left out of room {}: {} bytes, more than its {}", name, room.getId(),
                        size, section.maxFeedBytes());
                continue;
            }
            sections.put(name, value.get());
        }
        return sections;
    }

    private static int sizeOf(Object value) {
        try {
            return JSON.writeValueAsBytes(value).length;
        } catch (JsonProcessingException e) {
            return -1;
        }
    }

    // A status the TV can be in, and a short plain version: 400 invalid_body otherwise.
    private static void requireReadable(FeedReport report) {
        boolean readable = report != null && report.status() != null && STATUSES.contains(report.status())
                && (report.version() == null || VERSION.matcher(report.version()).matches());
        if (!readable) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
    }
}
