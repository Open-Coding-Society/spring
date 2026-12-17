package com.open.spring.mvc.calls.broadcast;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallIdentity;
import com.open.spring.mvc.calls.CallMedia;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.GaleneTokens;
import com.open.spring.mvc.calls.broadcast.CallBroadcast.Band;
import com.open.spring.mvc.calls.broadcast.CallBroadcast.Card;
import com.open.spring.mvc.calls.broadcast.CallBroadcast.Kind;
import com.open.spring.mvc.calls.broadcast.CallBroadcast.State;
import com.open.spring.mvc.calls.kit.CallServiceIdentities;
import com.open.spring.mvc.calls.pairing.CallDisplayClaimService;
import com.open.spring.mvc.calls.pairing.CallDisplayScreens;
import com.open.spring.mvc.calls.pairing.SyncedBeats;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

/**
 * A teacher's broadcasts to the school's paired TVs (a card, their screen, their camera or an
 * encoder), in memory. A broadcast starts on a beat every TV in its rooms can reach (SyncedBeats: the
 * console's "On air in 6"); each TV is told to ask again a second before it, and wipes in only if that
 * answer still lists it, so a Cancel before then reaches no screen. It runs until a teacher ends it,
 * its time is up (calls.broadcasts.max-minutes), or, for anything with media, the page sending it stops
 * asking about it for source-grace-seconds. A card goes out under either media; media needs Galène,
 * where each broadcast has a room of its own (tv-<id>) that Spring operates, so ending it sends
 * everyone out. Spring forgets every broadcast when it restarts.
 */
@Service
public class CallBroadcastService {

    /** Until this long before the beat a teacher may still cancel ("On air in 2" is the last chance). */
    public static final Duration CANCEL_BEFORE = Duration.ofSeconds(2);
    /** Ended broadcasts stay on the console this long, so it can say how it went. */
    static final Duration KEEP_ENDED = Duration.ofMinutes(10);

    private static final Logger logger = LoggerFactory.getLogger(CallBroadcastService.class);
    private static final Pattern PLAIN_GROUP = Pattern.compile("[A-Za-z0-9_-]{1,40}");

    /** POST /api/calls/broadcasts: what to send, where, and the release box for anything with people in it. */
    public record StartRequest(String kind, String title, Card card, List<Long> screens, Boolean releasesOnFile,
            Boolean audio) {}

    /** A screen as the console lists it to pick from. */
    public record ScreenChoice(long id, String name, String room, String contextType, boolean online, Instant offlineSince,
            CallBroadcastChannels.Channels channels) {}

    /** What a broadcast is doing on one of its screens: SHOWING, STARTING or OFFLINE (since its last poll). */
    public record ScreenState(long id, String name, String room, String state, Instant offlineSince, boolean soundBlocked) {}

    /** A broadcast as the console shows it. */
    public record View(String id, String kind, String band, String title, Card card, boolean audio, String state,
            Instant startsAt, Instant cancelUntil, Instant endsAt, boolean mine, String requestId, List<ScreenState> screens,
            int showing, Instant endedAt, String endedBecause) {}

    /** Whether a source can be used here, and the reason when it can't. */
    public record Source(boolean available, String reason) {}

    public record Limits(int titleLength, int cardLength, int maxLive, int maxMinutes, long cancelBeforeSeconds) {}

    /** GET /api/calls/broadcasts. */
    public record Overview(Instant serverTime, String media, Limits limits, Map<String, Source> sources,
            List<ScreenChoice> screens, List<View> live, List<View> ended) {}

    /** An answer the console times from: the server's clock and the broadcast. */
    public record Answer(Instant serverTime, View broadcast) {}

    /** An encoder's WHIP address and its station's key (Galène checks the key only when the encoder joins). */
    public record IngestKey(String whipUrl, String token, int expiresIn) {}

    /** A broadcast as a paired TV reads it in its feed (the "broadcast" section): a role on the band, never a name. */
    public record OnTv(String id, String kind, String band, String title, Card card, boolean audio, Instant startsAt,
            Instant endsAt, List<Long> screens, boolean watch) {}

    private final CallBroadcastSettings settings;
    private final CallsProperties properties;
    private final CallBroadcastScreens screens;
    private final SyncedBeats beats;
    private final CallMedia media;
    private final CallServiceIdentities services;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, CallBroadcast> broadcasts = new LinkedHashMap<>();

    @Autowired
    public CallBroadcastService(CallBroadcastSettings settings, CallsProperties properties, CallBroadcastScreens screens,
            SyncedBeats beats, CallMedia media, CallServiceIdentities services) {
        this(settings, properties, screens, beats, media, services, Clock.systemUTC());
    }

    public CallBroadcastService(CallBroadcastSettings settings, CallsProperties properties, CallBroadcastScreens screens,
            SyncedBeats beats, CallMedia media, CallServiceIdentities services, Clock clock) {
        this.settings = settings;
        this.properties = properties;
        this.screens = screens;
        this.beats = beats;
        this.media = media;
        this.services = services;
        this.clock = clock;
    }

    // ---- the console ----

    /** The teacher's console: their screens, the sources this school can use, and every broadcast. */
    public Overview overview(Person person) {
        requireBroadcaster(person);
        Instant now = clock.instant();
        List<CallBroadcast> over;
        List<View> live = new ArrayList<>();
        List<View> ended = new ArrayList<>();
        synchronized (this) {
            heardFrom(person, now);
            over = sweep(now);
            for (CallBroadcast broadcast : broadcasts.values()) {
                (broadcast.isOver() ? ended : live).add(view(broadcast, person, now));
            }
        }
        finish(over);
        ended.sort(Comparator.comparing(View::endedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        List<ScreenChoice> choices = screens.of(person, now).stream().map(screen -> choice(screen, now)).toList();
        return new Overview(now, properties.mediaName(), limits(), sources(), choices, live, ended);
    }

    /** Starts a teacher's broadcast on the screens they picked (none picked: every screen they paired). */
    public Answer start(Person person, StartRequest request) {
        requireBroadcaster(person);
        Kind kind = kindOf(request == null ? null : request.kind());
        String title = cleanTitle(request.title());
        Card card = kind == Kind.CARD ? cleanCard(request.card()) : null;
        requireReleases(kind, request.releasesOnFile());
        requireSource(kind);
        Instant now = clock.instant();
        Map<Long, String> rooms = pick(person, request.screens(), now);
        CallBroadcast broadcast = begin(kind, Band.TEACHER, title, card, Boolean.TRUE.equals(request.audio()), person.getUid(),
                kind.hasMedia() ? person.getUid() : null, rooms, Duration.ofMinutes(Math.max(1, settings.getMaxMinutes())), null);
        return new Answer(now, view(broadcast, person, now));
    }

    /**
     * Ends a broadcast: any teacher may end any broadcast. Before the TVs' confirming poll (a second
     * before the beat) it is a Cancel and no TV shows it; after, it ends where it is showing.
     */
    public Answer end(Person person, String id) {
        requireBroadcaster(person);
        Instant now = clock.instant();
        CallBroadcast broadcast = close(id, now);
        if (broadcast == null) {
            throw notFound();
        }
        return new Answer(now, view(broadcast, person, now));
    }

    /**
     * The pass the page sending a broadcast's media joins its room with (present), or, for an encoder,
     * the WHIP address and the station's key. Only the page whose broadcast it is (the teacher's, or the
     * student's segment) may have it.
     */
    public Object pass(Person person, String id) {
        requireOn();
        Instant now = clock.instant();
        CallBroadcast broadcast;
        List<CallBroadcast> over;
        synchronized (this) {
            over = sweep(now);
            broadcast = going(id);
            if (broadcast != null && broadcast.kind.hasMedia() && person.getUid().equals(broadcast.sourceUid)) {
                broadcast.sourceSeen = now;
            }
        }
        finish(over);
        if (broadcast == null || !broadcast.kind.hasMedia()) {
            throw notFound();
        }
        if (!person.getUid().equals(broadcast.sourceUid)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_YOURS");
        }
        requireGalene();
        media.ready(broadcast.mediaRoom);
        CallsProperties.Galene galene = properties.getGalene();
        if (broadcast.kind == Kind.ENCODER) {
            String station = services.register(new CallBroadcastStation(), broadcast.id).identity();
            synchronized (this) {
                broadcast.stationIdentity = station;
            }
            String token = GaleneTokens.pass(properties, station, broadcast.mediaRoom, List.of("present"));
            String whip = galene.audience(broadcast.mediaRoom) + ".whip";
            return new IngestKey(whip, token, properties.getTokenTtlSeconds());
        }
        String identity = CallIdentity.of(person.getUid(), properties.identityKey());
        return new CallTokenService.JoinToken(galene.endpoint(), galene.groupOf(broadcast.mediaRoom),
                GaleneTokens.pass(properties, identity, broadcast.mediaRoom, List.of("present")),
                properties.getTokenTtlSeconds(), false, CallsProperties.GALENE, null);
    }

    /** A paired TV's watch pass for a broadcast with media that goes to it. */
    public CallTokenService.JoinToken watch(long screenId, String id) {
        requireOn();
        Instant now = clock.instant();
        CallBroadcast broadcast;
        List<CallBroadcast> over;
        synchronized (this) {
            over = sweep(now);
            broadcast = broadcasts.get(id == null ? "" : id);
            if (broadcast == null || broadcast.isOver() || !broadcast.kind.hasMedia()
                    || !broadcast.screenRooms.containsKey(screenId) || screens.find(screenId, now).isEmpty()) {
                broadcast = null;
            }
        }
        finish(over);
        if (broadcast == null) {
            throw notFound();
        }
        requireGalene();
        media.ready(broadcast.mediaRoom);
        String identity = CallIdentity.ofKind(CallDisplayClaimService.SCREEN_KIND, String.valueOf(screenId),
                properties.identityKey());
        CallsProperties.Galene galene = properties.getGalene();
        return new CallTokenService.JoinToken(galene.endpoint(), galene.groupOf(broadcast.mediaRoom),
                GaleneTokens.watch(properties, identity, broadcast.mediaRoom), properties.getTokenTtlSeconds(), false,
                CallsProperties.GALENE, null);
    }

    /** Which student segments a paired screen takes (any teacher may set it; the screen must still be paired). */
    public CallBroadcastChannels.Channels setChannels(Person person, long id, Boolean school, List<String> courses) {
        requireBroadcaster(person);
        screens.find(id, clock.instant()).orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "SCREEN_NOT_FOUND"));
        return screens.setChannels(id, school == null || school, courses);
    }

    // ---- the TVs ----

    /** The broadcasts going to screens in this call room, as its TVs read them; empty when there are none. */
    public List<OnTv> forRoom(String roomName) {
        if (!settings.isEnabled()) {
            return List.of();
        }
        Instant now = clock.instant();
        List<OnTv> going = new ArrayList<>();
        List<CallBroadcast> over;
        synchronized (this) {
            over = sweep(now);
            for (CallBroadcast broadcast : broadcasts.values()) {
                if (broadcast.isOver() || !broadcast.goesTo(roomName)) {
                    continue;
                }
                List<Long> here = broadcast.screenRooms.entrySet().stream()
                        .filter(entry -> entry.getValue().equals(roomName)).map(Map.Entry::getKey).toList();
                going.add(new OnTv(broadcast.id, broadcast.kind.name(), broadcast.band.name(), broadcast.title, broadcast.card,
                        broadcast.audio, broadcast.startsAt, broadcast.endsAt, here, broadcast.kind.hasMedia()));
            }
        }
        finish(over);
        return going;
    }

    // ---- for the station (CallBroadcastRequests) ----

    /** Starts an approved student segment on the screens worked out for it, under the student band. */
    Answer startSegment(Person teacher, Kind kind, String title, Card card, String requesterUid, Map<Long, String> rooms,
            int minutes, String requestId) {
        requireSource(kind);
        Instant now = clock.instant();
        CallBroadcast broadcast = begin(kind, Band.STUDENT, title, card, false, teacher.getUid(),
                kind.hasMedia() ? requesterUid : null, rooms, Duration.ofMinutes(minutes), requestId);
        return new Answer(now, view(broadcast, teacher, now));
    }

    /** A broadcast's state now, for a station request that started one; empty once it is forgotten. */
    Optional<State> stateOf(String id) {
        Instant now = clock.instant();
        List<CallBroadcast> over;
        Optional<State> state;
        synchronized (this) {
            over = sweep(now);
            state = Optional.ofNullable(broadcasts.get(id)).map(broadcast -> broadcast.state(now));
        }
        finish(over);
        return state;
    }

    /** Ends a segment its student or a teacher took back, whoever asks: the station checked who may. */
    void stop(String id) {
        close(id, clock.instant());
    }

    // Ends a broadcast still going, or returns null. Before the TVs' confirming poll (a second before the
    // beat) no screen has it yet, so that is a Cancel.
    private CallBroadcast close(String id, Instant now) {
        List<CallBroadcast> over;
        CallBroadcast broadcast;
        synchronized (this) {
            over = sweep(now);
            broadcast = going(id);
            if (broadcast != null) {
                broadcast.cancelled = now.isBefore(broadcast.startsAt.minus(SyncedBeats.LEAD));
                broadcast.endedAt = now;
                broadcast.endedBecause = broadcast.cancelled ? "CANCELLED" : "ENDED";
                over.add(broadcast);
            }
        }
        finish(over);
        return broadcast;
    }

    /** The student sending a segment's screen is still there: their panel asked about it. */
    synchronized void heardFromSource(String id, String uid) {
        CallBroadcast broadcast = broadcasts.get(id);
        if (broadcast != null && uid.equals(broadcast.sourceUid)) {
            broadcast.sourceSeen = clock.instant();
        }
    }

    Kind kindOf(String kind) {
        try {
            return Kind.valueOf(kind == null ? "" : kind.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw badBroadcast();
        }
    }

    String cleanTitle(String title) {
        String clean = title == null ? "" : title.strip();
        if (clean.isEmpty() || clean.length() > settings.getTitleLength()) {
            throw badBroadcast();
        }
        return clean;
    }

    Card cleanCard(Card card) {
        if (card == null) {
            throw badBroadcast();
        }
        String title = cleanTitle(card.title());
        String body = card.body() == null ? "" : card.body().strip();
        if (body.length() > settings.getCardLength()) {
            throw badBroadcast();
        }
        return new Card(title, body);
    }

    static void requireReleases(Kind kind, Boolean releasesOnFile) {
        if (kind.hasMedia() && !Boolean.TRUE.equals(releasesOnFile)) {
            throw new CallException(HttpStatus.BAD_REQUEST, "RELEASES_REQUIRED");
        }
    }

    void requireOn() {
        if (!settings.isEnabled()) {
            throw new CallException(HttpStatus.NOT_FOUND, "BROADCASTS_OFF");
        }
    }

    static CallException badBroadcast() {
        return new CallException(HttpStatus.BAD_REQUEST, "BAD_BROADCAST");
    }

    // ---- inside ----

    private void requireBroadcaster(Person person) {
        requireOn();
        CallRoles.requireStaff(person);
    }

    private boolean galene() {
        return !properties.isMesh() && properties.getGalene().isConfigured();
    }

    private void requireGalene() {
        if (!galene()) {
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE");
        }
    }

    private boolean ingest() {
        return settings.isIngestEnabled() && PLAIN_GROUP.matcher(settings.ingestName()).matches();
    }

    void requireSource(Kind kind) {
        if (!kind.hasMedia()) {
            return;
        }
        requireGalene();
        if (kind == Kind.ENCODER && !ingest()) {
            throw new CallException(HttpStatus.CONFLICT, "INGEST_OFF");
        }
    }

    private Map<String, Source> sources() {
        Map<String, Source> sources = new LinkedHashMap<>();
        Source media = galene() ? new Source(true, null) : new Source(false, "MEDIA_UNAVAILABLE");
        sources.put(Kind.CARD.name(), new Source(true, null));
        sources.put(Kind.SCREEN.name(), media);
        sources.put(Kind.CAMERA.name(), media);
        sources.put(Kind.ENCODER.name(), !media.available() ? media : ingest() ? media : new Source(false, "INGEST_OFF"));
        return sources;
    }

    private Limits limits() {
        return new Limits(settings.getTitleLength(), settings.getCardLength(), settings.getMaxLive(), settings.getMaxMinutes(),
                CANCEL_BEFORE.toSeconds());
    }

    // The screens a teacher picked, each with its room; 404 for one that isn't theirs, 409 when there are none.
    private Map<Long, String> pick(Person person, List<Long> wanted, Instant now) {
        List<CallBroadcastScreens.Paired> mine = screens.of(person, now);
        Map<Long, String> rooms = new LinkedHashMap<>();
        if (wanted == null || wanted.isEmpty()) {
            mine.forEach(screen -> rooms.put(screen.id(), screen.roomName()));
        } else {
            for (Long id : wanted) {
                CallBroadcastScreens.Paired screen = mine.stream().filter(each -> id != null && each.id() == id).findFirst()
                        .orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "SCREEN_NOT_FOUND"));
                rooms.put(screen.id(), screen.roomName());
            }
        }
        if (rooms.isEmpty()) {
            throw new CallException(HttpStatus.CONFLICT, "NO_SCREENS");
        }
        return rooms;
    }

    // Puts a broadcast on the beat of every room it goes to; refuses one past max-live.
    private CallBroadcast begin(Kind kind, Band band, String title, Card card, boolean audio, String fromUid, String sourceUid,
            Map<Long, String> rooms, Duration runs, String requestId) {
        if (rooms.isEmpty()) {
            throw new CallException(HttpStatus.CONFLICT, "NO_SCREENS");
        }
        Instant now = clock.instant();
        CallBroadcast broadcast;
        List<CallBroadcast> over;
        synchronized (this) {
            over = sweep(now);
            long going = broadcasts.values().stream().filter(each -> !each.isOver()).count();
            if (going >= Math.max(1, settings.getMaxLive())) {
                broadcast = null;
            } else {
                broadcast = schedule(kind, band, title, card, audio, fromUid, sourceUid, rooms, runs, requestId, now);
            }
        }
        finish(over);
        if (broadcast == null) {
            throw new CallException(HttpStatus.CONFLICT, "TOO_MANY_BROADCASTS");
        }
        logger.info("Broadcast {} ({}) set for {} on {} screens", broadcast.id, kind, broadcast.startsAt, rooms.size());
        return broadcast;
    }

    // A new broadcast on the beat of every room it goes to. Call holding the lock.
    private CallBroadcast schedule(Kind kind, Band band, String title, Card card, boolean audio, String fromUid,
            String sourceUid, Map<Long, String> rooms, Duration runs, String requestId, Instant now) {
        String id = newId();
        Instant startsAt = null;
        for (String room : new LinkedHashSet<>(rooms.values())) {
            Instant at = beats.schedule(room);
            startsAt = startsAt == null || at.isAfter(startsAt) ? at : startsAt;
        }
        String mediaRoom = !kind.hasMedia() ? null : kind == Kind.ENCODER ? settings.ingestName() + "/tv-" + id : "tv-" + id;
        CallBroadcast broadcast = new CallBroadcast(id, kind, band, title, card, audio, fromUid, sourceUid, rooms, startsAt,
                startsAt.plus(runs), mediaRoom, requestId, now);
        broadcasts.put(id, broadcast);
        return broadcast;
    }

    private String newId() {
        String id;
        do {
            byte[] bytes = new byte[12];
            random.nextBytes(bytes);
            id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        } while (broadcasts.containsKey(id));
        return id;
    }

    // A broadcast still counting down or live, or null. Call holding the lock.
    private CallBroadcast going(String id) {
        CallBroadcast broadcast = broadcasts.get(id == null ? "" : id);
        return broadcast == null || broadcast.isOver() ? null : broadcast;
    }

    static CallException notFound() {
        return new CallException(HttpStatus.NOT_FOUND, "BROADCAST_NOT_FOUND");
    }

    // The console of a teacher sending media asked about it: their broadcasts' source is still there.
    private void heardFrom(Person person, Instant now) {
        broadcasts.values().stream().filter(broadcast -> !broadcast.isOver() && person.getUid().equals(broadcast.sourceUid))
                .forEach(broadcast -> broadcast.sourceSeen = now);
    }

    // Ends what ran out of time or lost its source, and forgets what ended long ago. Call holding the lock;
    // finish() the result outside it.
    private List<CallBroadcast> sweep(Instant now) {
        List<CallBroadcast> over = new ArrayList<>();
        Duration grace = Duration.ofSeconds(Math.max(1, settings.getSourceGraceSeconds()));
        for (CallBroadcast broadcast : broadcasts.values()) {
            if (broadcast.isOver()) {
                continue;
            }
            if (!now.isBefore(broadcast.endsAt)) {
                broadcast.endedAt = broadcast.endsAt;
                broadcast.endedBecause = "TIME_UP";
                over.add(broadcast);
            } else if (broadcast.kind.hasMedia() && now.isAfter(broadcast.sourceSeen.plus(grace))) {
                broadcast.endedAt = now;
                broadcast.endedBecause = "SOURCE_GONE";
                over.add(broadcast);
            }
        }
        broadcasts.values().removeIf(broadcast -> broadcast.isOver() && broadcast.endedAt.isBefore(now.minus(KEEP_ENDED)));
        return over;
    }

    // Sends everyone out of the ended broadcasts' rooms and lets their stations go. Galène may be slow,
    // so this runs outside the lock; a failure only means the room empties when its passes run out.
    private void finish(List<CallBroadcast> over) {
        for (CallBroadcast broadcast : over) {
            logger.info("Broadcast {} is over: {}", broadcast.id, broadcast.endedBecause);
            if (broadcast.stationIdentity != null) {
                services.forget(broadcast.stationIdentity);
            }
            if (broadcast.mediaRoom != null && galene()) {
                try {
                    media.end(broadcast.mediaRoom);
                } catch (RuntimeException e) {
                    logger.warn("Broadcast {}'s room could not be emptied: {}", broadcast.id, e.getMessage());
                }
            }
        }
    }

    private ScreenChoice choice(CallBroadcastScreens.Paired screen, Instant now) {
        boolean online = screens.online(screen.id(), now);
        Instant since = online ? null : screens.lastPoll(screen.id()).map(CallDisplayScreens.Status::at).orElse(null);
        return new ScreenChoice(screen.id(), screen.name(), screen.roomTitle(), screen.contextType(), online, since,
                screens.channelsOf(screen.id()));
    }

    private View view(CallBroadcast broadcast, Person person, Instant now) {
        List<ScreenState> states = new ArrayList<>();
        int showing = 0;
        for (Long id : broadcast.screenRooms.keySet()) {
            ScreenState state = screenState(broadcast, id, now);
            if ("SHOWING".equals(state.state())) {
                showing++;
            }
            states.add(state);
        }
        State state = broadcast.state(now);
        return new View(broadcast.id, broadcast.kind.name(), broadcast.band.name(), broadcast.title, broadcast.card,
                broadcast.audio, state.name(), broadcast.startsAt, broadcast.startsAt.minus(CANCEL_BEFORE), broadcast.endsAt,
                person.getUid().equals(broadcast.fromUid), broadcast.requestId, states, showing, broadcast.endedAt,
                broadcast.endedBecause);
    }

    // A screen shows a broadcast once the beat has passed and it polled in the confirming window or
    // after; until then it is starting; one that stopped polling is offline since its last poll. A
    // broadcast that ended counts the screens that were showing it when it did.
    private ScreenState screenState(CallBroadcast broadcast, long id, Instant now) {
        Optional<CallBroadcastScreens.Paired> paired = screens.find(id, now);
        String name = paired.map(CallBroadcastScreens.Paired::name).orElse("");
        String room = paired.map(CallBroadcastScreens.Paired::roomTitle).orElse("");
        Optional<CallDisplayScreens.Status> last = screens.lastPoll(id);
        Instant at = broadcast.endedAt != null ? broadcast.endedAt : now;
        boolean blocked = broadcast.audio && last.map(CallDisplayScreens.Status::soundBlocked).orElse(false);
        boolean online = last.map(status -> !status.at().isBefore(at.minus(screens.onlineWithin()))).orElse(false);
        if (!online || broadcast.cancelled) {
            return new ScreenState(id, name, room, broadcast.cancelled ? "STARTING" : "OFFLINE",
                    last.map(CallDisplayScreens.Status::at).orElse(null), false);
        }
        Instant confirming = broadcast.startsAt.minus(SyncedBeats.LEAD).minus(SyncedBeats.MAX_JITTER);
        boolean confirmed = !last.get().at().isBefore(confirming);
        String state = confirmed && !at.isBefore(broadcast.startsAt) ? "SHOWING" : "STARTING";
        return new ScreenState(id, name, room, state, null, blocked);
    }
}
