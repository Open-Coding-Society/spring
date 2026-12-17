package com.open.spring.mvc.calls.stage;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.calls.CallScheduler;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.display.CallDisplayService;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.pairing.SyncedBeats;
import com.open.spring.mvc.person.Person;

/**
 * Each call's run of show, in memory: the lineup (a team name or a typed label, the person whose screen
 * goes on the room TV if there is one, the minutes, and the page that takes feedback), who is on now and
 * until when, the feedback gap after a slot, the finished readout, and whether the TV is blanked.
 * Moderators change it; anyone allowed in the call reads it (GET .../stage and the envelope's stage
 * section); paired TVs read a copy with labels and positions only (CallStageSection).
 *
 * <p>A presenter with a person is asked through the display core's one ask path when their slot starts:
 * their screen reaches the TV only after they tap Show it, and Next, Blank and Clear take it off, so every
 * re-show asks again. Under mesh no screen can reach the TV, so nobody is asked. When a TV watches the
 * room, a change starts on a synced beat so every TV switches together. Cleared when the call ends.
 */
@Service
public class CallStageService {

    /** How long the feedback QR shows after a slot with a feedback page, before the next slot starts. */
    public static final Duration FEEDBACK = Duration.ofSeconds(30);
    /** How long the TV holds "That's the show" before it goes back to its board. */
    public static final Duration FINISHED = Duration.ofSeconds(60);
    public static final int MIN_MINUTES = 1;
    public static final int MAX_MINUTES = 60;
    public static final int MAX_LABEL = 60;
    public static final int MAX_TOPIC = 120;
    /** The most bytes of JSON one room's stage may take in the envelope (CallStageSection.maxBytes). */
    public static final int MAX_BYTES = 12_288;

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,16}");
    private static final Pattern IDENTITY = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    // A path on this site: no scheme, no host, no "..", nothing a link could escape with.
    private static final Pattern TOPIC = Pattern.compile("/[A-Za-z0-9._~%/-]{0," + (MAX_TOPIC - 1) + "}");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> ACTIONS = Set.of("start", "next", "previous", "blank", "clear");

    /** One slot as the teacher planned it. label is null for a person added with no team name. */
    public record Entry(String id, String label, String identity, int minutes, String topic) {}

    /** One slot as PUT .../stage/lineup sends it: an id only for a slot the page already had. */
    public record EntryRequest(String id, String label, String identity, Integer minutes, String topic) {}

    /** The QR after a slot: the slot's id, from when the TVs show it until the next slot starts. */
    public record Feedback(String entry, String from, String until) {}

    /** The end of the show: the slots that ran, their planned and actual seconds, and the readout's hold. */
    public record Finished(int slots, long plannedSeconds, long ranSeconds, String from, String until) {}

    /**
     * A room's run of show as pages in the call read it. current is -1 before Start and lineup.size()
     * once the show has finished; startsAt is when every TV switches; startedAt is when the slot's
     * clock starts (later than startsAt by the feedback gap). Times are ISO-8601.
     */
    public record View(long v, List<Entry> lineup, int current, String startedAt, String endsAt, boolean blank,
            String startsAt, Feedback feedback, Finished finished) {}

    /**
     * What the routes answer: whether the asker may run the show, the stage (null when it has none), and
     * Spring's time when it answered, so a page that isn't in the call (the phone clicker) times the
     * slot by Spring's clock rather than its own.
     */
    public record Answer(boolean canRun, View stage, String serverTime) {}

    /** A slot on the TV: its label (null when it has none) and its place in the lineup, from 1. */
    public record TvSlot(String label, int position) {}

    /** The QR on the TV: the slot's label and place, and the page its feedback goes to. */
    public record TvFeedback(String label, int position, String topic, String from, String until) {}

    /** The TV's copy of the stage: no identity and no name, only labels and places. */
    public record TvView(long v, int total, int current, TvSlot now, TvSlot next, String startedAt, String endsAt,
            String startsAt, boolean blank, TvFeedback feedback, Finished finished) {}

    // One room's show. Its own monitor guards it; the display core is called with it held, and the
    // envelope that call publishes reads the show back on the same thread.
    private static final class Show {
        final List<Entry> lineup = new ArrayList<>();
        final Map<String, Long> ran = new LinkedHashMap<>(); // seconds each slot ran, by entry id
        int current = -1;
        Instant startsAt;
        Instant startedAt;
        Instant endsAt;
        boolean blank;
        Instant feedbackFrom;
        Instant feedbackUntil;
        String feedbackEntry;
        Finished finished;
        Instant finishedUntil;
        String onStage; // the identity the stage asked to show, or null
        long version;
        int nextId = 1;

        boolean running() {
            return current >= 0 && current < lineup.size();
        }
    }

    private final Map<String, Show> shows = new ConcurrentHashMap<>();
    private final CallRoomService rooms;
    private final CallDisplayService display;
    private final CallPresence presence;
    private final CallDirectory directory;
    private final SyncedBeats beats;
    private final CallScheduler scheduler;
    private final CallsProperties properties;
    private final CallPolicySettings policy;
    private final CallStageProperties settings;
    private final Clock clock;

    @Autowired
    public CallStageService(CallRoomService rooms, CallDisplayService display, CallPresence presence,
            CallDirectory directory, SyncedBeats beats, CallScheduler scheduler, CallsProperties properties,
            CallPolicySettings policy, CallStageProperties settings) {
        this(rooms, display, presence, directory, beats, scheduler, properties, policy, settings, Clock.systemUTC());
    }

    public CallStageService(CallRoomService rooms, CallDisplayService display, CallPresence presence,
            CallDirectory directory, SyncedBeats beats, CallScheduler scheduler, CallsProperties properties,
            CallPolicySettings policy, CallStageProperties settings, Clock clock) {
        this.rooms = rooms;
        this.display = display;
        this.presence = presence;
        this.directory = directory;
        this.beats = beats;
        this.scheduler = scheduler;
        this.properties = properties;
        this.policy = policy;
        this.settings = settings;
        this.clock = clock;
    }

    // ---- the routes ----

    /** GET .../stage: the stage for anyone allowed in the room, 403 NOT_A_MEMBER otherwise. */
    public Answer view(Person person, long callId) {
        CallRoomEntity room = rooms.find(person, callId);
        return answer(isModerator(person), state(room.getRoomName()).orElse(null));
    }

    /**
     * PUT .../stage/lineup: a moderator's new lineup. 400 LINEUP_TOO_LONG past calls.stage.max-lineup (or
     * the envelope's room for it), 400 invalid_body for a slot with no label and no person, minutes outside
     * 1-60, an identity that isn't one, or a feedback page that isn't a path on this site. The person on now
     * stays on, with their slot's start, when their slot is still in it; a lineup without them stops the show.
     */
    public Answer lineup(Person moderator, long callId, List<EntryRequest> entries) {
        String roomName = runnable(moderator, callId).getRoomName();
        if (entries == null) {
            throw badBody();
        }
        if (entries.size() > settings.getMaxLineup()) {
            throw full();
        }
        List<Entry> checked = new ArrayList<>();
        for (EntryRequest entry : entries) {
            checked.add(checkedEntry(entry));
        }
        View after = locked(roomName, true, show -> {
            Instant now = clock.instant();
            List<Entry> lineup = withIds(show, checked);
            if (sizeOf(lineup) > MAX_BYTES - 1024) {
                throw full();
            }
            String onNow = show.running() ? show.lineup.get(show.current).id() : null;
            show.lineup.clear();
            show.lineup.addAll(lineup);
            Set<String> ids = new HashSet<>();
            lineup.forEach(entry -> ids.add(entry.id()));
            show.ran.keySet().retainAll(ids);
            int index = onNow == null ? -1 : indexOf(show, onNow);
            if (index >= 0) {
                show.current = index;
                show.endsAt = show.startedAt.plus(minutes(show.lineup.get(index)));
            } else {
                stop(show);
            }
            changed(show, roomName, now);
            return view(show);
        });
        directory.publish(roomName);
        return answer(true, after);
    }

    /**
     * POST .../stage/{action}: start (from the first slot), next, previous, blank (or back from blank) and
     * clear. 409 NOT_ON_STAGE for start with an empty lineup, or next, previous and blank before Start;
     * 404 UNKNOWN_ACTION for any other action. Next during a feedback gap starts the waiting slot at once;
     * Next once the show has finished and Previous on the first slot change nothing.
     */
    public Answer act(Person moderator, long callId, String action) {
        String roomName = runnable(moderator, callId).getRoomName();
        if (action == null || !ACTIONS.contains(action)) {
            throw new CallException(HttpStatus.NOT_FOUND, "UNKNOWN_ACTION");
        }
        if ("clear".equals(action)) {
            clear(roomName);
            directory.publish(roomName);
            return answer(true, null);
        }
        View after = locked(roomName, false, show -> {
            if (show == null) {
                throw notOnStage();
            }
            Instant now = clock.instant();
            switch (action) {
                case "start" -> start(show, roomName, now);
                case "next" -> next(show, roomName, now);
                case "previous" -> previous(show, roomName, now);
                default -> blank(show);
            }
            changed(show, roomName, now);
            return view(show);
        });
        directory.publish(roomName);
        return answer(true, after);
    }

    // Runs change on the room's show (made first when make is true, else null when there is none) with its
    // monitor held. A show that Clear or the call's end took out of the map meanwhile is looked up again,
    // so a change never lands on one nobody can see.
    private View locked(String roomName, boolean make, Function<Show, View> change) {
        while (true) {
            Show show = make ? shows.computeIfAbsent(roomName, key -> new Show()) : shows.get(roomName);
            if (show == null) {
                return change.apply(null);
            }
            synchronized (show) {
                if (shows.get(roomName) == show) {
                    return change.apply(show);
                }
            }
        }
    }

    /** The call ended: its stage goes. The display core clears the room's screens itself. */
    @EventListener
    public void ended(CallEnded event) {
        if (event.room() != null) {
            shows.remove(event.room().getRoomName());
        }
    }

    // ---- what the sections read ----

    /** The room's stage as pages in the call read it, or empty when it has none. */
    public Optional<View> state(String roomName) {
        Show show = shows.get(roomName);
        if (show == null) {
            return Optional.empty();
        }
        synchronized (show) {
            return Optional.of(view(show));
        }
    }

    /**
     * The TV's copy: empty before Start, once the finished readout's minute is over, and with no stage.
     * Labels and places only; a slot with no label is its place ("Presenter 2" on the TV).
     */
    public Optional<TvView> tv(String roomName, Instant now) {
        Show show = shows.get(roomName);
        if (show == null) {
            return Optional.empty();
        }
        synchronized (show) {
            boolean finished = show.finished != null && show.current >= show.lineup.size();
            if (!show.running() && !(finished && now.isBefore(show.finishedUntil))) {
                return Optional.empty();
            }
            int total = show.lineup.size();
            TvSlot onNow = show.running() ? slot(show, show.current) : null;
            TvSlot next = show.current + 1 < total ? slot(show, show.current + 1) : null;
            TvFeedback feedback = null;
            if (show.feedbackEntry != null && now.isBefore(show.feedbackUntil)) {
                int index = indexOf(show, show.feedbackEntry);
                if (index >= 0) {
                    Entry entry = show.lineup.get(index);
                    feedback = new TvFeedback(entry.label(), index + 1, entry.topic(), iso(show.feedbackFrom),
                            iso(show.feedbackUntil));
                }
            }
            return Optional.of(new TvView(show.version, total, show.current, onNow, next, iso(show.startedAt),
                    iso(show.endsAt), iso(show.startsAt), show.blank, feedback, show.finished));
        }
    }

    // ---- the actions ----

    private void start(Show show, String roomName, Instant now) {
        if (show.lineup.isEmpty()) {
            throw notOnStage();
        }
        Instant at = beat(roomName, now);
        show.ran.clear();
        show.finished = null;
        show.finishedUntil = null;
        clearFeedback(show);
        show.blank = false;
        begin(show, 0, at, at);
    }

    private void next(Show show, String roomName, Instant now) {
        if (show.current < 0 || show.lineup.isEmpty()) {
            throw notOnStage();
        }
        if (!show.running()) {
            return; // the show has finished
        }
        if (show.feedbackEntry != null && show.startedAt.isAfter(now)) {
            // Next during the gap: the waiting slot starts now and the QR goes.
            Instant at = beat(roomName, now);
            show.feedbackUntil = at;
            begin(show, show.current, at, at);
            return;
        }
        Entry ending = show.lineup.get(show.current);
        show.ran.put(ending.id(), show.startedAt.isAfter(now) ? 0 : Duration.between(show.startedAt, now).getSeconds());
        Instant at = beat(roomName, now);
        clearFeedback(show);
        if (ending.topic() != null) {
            show.feedbackEntry = ending.id();
            show.feedbackFrom = at;
            show.feedbackUntil = at.plus(FEEDBACK);
        }
        Instant slotStart = show.feedbackEntry != null ? show.feedbackUntil : at;
        show.blank = false;
        if (show.current + 1 >= show.lineup.size()) {
            show.current = show.lineup.size();
            show.startsAt = at;
            show.startedAt = null;
            show.endsAt = null;
            show.finished = finished(show, slotStart);
            show.finishedUntil = slotStart.plus(FINISHED);
        } else {
            begin(show, show.current + 1, at, slotStart);
        }
    }

    private void previous(Show show, String roomName, Instant now) {
        if (show.current < 0 || show.lineup.isEmpty()) {
            throw notOnStage();
        }
        if (show.current == 0) {
            return;
        }
        int back = Math.min(show.current, show.lineup.size()) - 1;
        if (show.running()) {
            show.ran.remove(show.lineup.get(show.current).id());
        }
        show.ran.remove(show.lineup.get(back).id());
        Instant at = beat(roomName, now);
        clearFeedback(show);
        show.finished = null;
        show.finishedUntil = null;
        show.blank = false;
        begin(show, back, at, at);
    }

    private void blank(Show show) {
        if (!show.running() && show.finished == null) {
            throw notOnStage();
        }
        show.blank = !show.blank;
    }

    private void clear(String roomName) {
        Show show = shows.get(roomName);
        if (show == null) {
            return;
        }
        synchronized (show) {
            shows.remove(roomName, show);
            show.version++;
            stop(show);
            String off = show.onStage;
            show.onStage = null;
            if (off != null && asks()) {
                display.takeOff(roomName, off);
            }
        }
    }

    // ---- the presenter and the clock ----

    // After any change: a new version, the presenter put on or taken off to match, and a check at the
    // slot's start when that is still ahead (a synced beat or the feedback gap).
    private void changed(Show show, String roomName, Instant now) {
        show.version++;
        settle(show, roomName, now);
    }

    private void settle(Show show, String roomName, Instant now) {
        String wanted = wantedOnStage(show, now);
        if (!Objects.equals(wanted, show.onStage)) {
            String off = show.onStage;
            show.onStage = wanted;
            if (off != null) {
                display.takeOff(roomName, off);
            }
            if (wanted != null) {
                display.ask(roomName, wanted, false);
            }
        }
        if (show.running() && show.startedAt != null && show.startedAt.isAfter(now)) {
            long version = show.version;
            scheduler.schedule(() -> settleLater(roomName, version), Duration.between(now, show.startedAt));
        }
    }

    // A check that came due: dropped when the show changed since it was set (Next, Clear, a new lineup).
    private void settleLater(String roomName, long version) {
        Show show = shows.get(roomName);
        if (show == null) {
            return;
        }
        synchronized (show) {
            if (show.version == version) {
                settle(show, roomName, clock.instant());
            }
        }
    }

    // The person on now once their slot has started, unless the TV is blank; nobody when no screen can reach the TV.
    private String wantedOnStage(Show show, Instant now) {
        if (!asks() || show.blank || !show.running() || show.startedAt == null || show.startedAt.isAfter(now)) {
            return null;
        }
        return show.lineup.get(show.current).identity();
    }

    // Under mesh (or Galène not set up) no shared screen reaches a TV, so the stage asks nobody.
    private boolean asks() {
        return !properties.isMesh() && properties.isMediaConfigured();
    }

    // Now, or the next synced beat when a TV watches the room, so every TV switches together.
    private Instant beat(String roomName, Instant now) {
        Duration recent = Duration.ofSeconds(3L * Math.max(1, properties.getFeed().getMinPollSeconds()));
        boolean watched = presence.displayConnected(roomName) || presence.feedPolledSince(roomName, now.minus(recent));
        return watched ? beats.schedule(roomName) : now;
    }

    private static void begin(Show show, int index, Instant startsAt, Instant startedAt) {
        show.current = index;
        show.startsAt = startsAt;
        show.startedAt = startedAt;
        show.endsAt = startedAt.plus(minutes(show.lineup.get(index)));
    }

    private static void stop(Show show) {
        show.current = -1;
        show.startsAt = null;
        show.startedAt = null;
        show.endsAt = null;
        show.blank = false;
        show.finished = null;
        show.finishedUntil = null;
        clearFeedback(show);
    }

    private static void clearFeedback(Show show) {
        show.feedbackEntry = null;
        show.feedbackFrom = null;
        show.feedbackUntil = null;
    }

    // The slots that ran (a slot skipped before it began doesn't count), planned against what they took.
    private static Finished finished(Show show, Instant from) {
        int slots = 0;
        long planned = 0;
        long ran = 0;
        for (Entry entry : show.lineup) {
            Long seconds = show.ran.get(entry.id());
            if (seconds != null && seconds > 0) {
                slots++;
                planned += minutes(entry).getSeconds();
                ran += seconds;
            }
        }
        return new Finished(slots, planned, ran, iso(from), iso(from.plus(FINISHED)));
    }

    private static Duration minutes(Entry entry) {
        return Duration.ofMinutes(entry.minutes());
    }

    // ---- checks ----

    private Answer answer(boolean canRun, View stage) {
        return new Answer(canRun, stage, clock.instant().toString());
    }

    private CallRoomEntity runnable(Person moderator, long callId) {
        if (!isModerator(moderator)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_MODERATOR");
        }
        return rooms.find(moderator, callId);
    }

    private boolean isModerator(Person person) {
        return policy.getModeratorRoles().stream().anyMatch(person::hasRole);
    }

    private Entry checkedEntry(EntryRequest entry) {
        if (entry == null) {
            throw badBody();
        }
        String label = entry.label() == null ? null : entry.label().strip();
        if (label != null && (label.isEmpty() || label.length() > MAX_LABEL || CONTROL.matcher(label).find())) {
            throw badBody();
        }
        String identity = entry.identity();
        if (identity != null && !IDENTITY.matcher(identity).matches()) {
            throw badBody();
        }
        if (label == null && identity == null) {
            throw badBody();
        }
        int minutes = entry.minutes() == null ? settings.defaultMinutes() : entry.minutes();
        if (minutes < MIN_MINUTES || minutes > MAX_MINUTES) {
            throw badBody();
        }
        String topic = entry.topic();
        if (topic != null && (!TOPIC.matcher(topic).matches() || topic.contains("//") || topic.contains(".."))) {
            throw badBody();
        }
        String id = entry.id() != null && ID.matcher(entry.id()).matches() ? entry.id() : null;
        return new Entry(id, label, identity, minutes, topic);
    }

    // Keeps a slot's id when the page sent a good one that isn't taken; gives the rest new ones.
    private static List<Entry> withIds(Show show, List<Entry> entries) {
        Set<String> taken = new HashSet<>();
        List<Entry> out = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.id() != null && taken.add(entry.id())) {
                out.add(entry);
            } else {
                out.add(null);
            }
        }
        for (int i = 0; i < out.size(); i++) {
            if (out.get(i) == null) {
                String id;
                do {
                    id = "s" + show.nextId++;
                } while (!taken.add(id));
                Entry entry = entries.get(i);
                out.set(i, new Entry(id, entry.label(), entry.identity(), entry.minutes(), entry.topic()));
            }
        }
        return out;
    }

    private static int indexOf(Show show, String id) {
        for (int i = 0; i < show.lineup.size(); i++) {
            if (show.lineup.get(i).id().equals(id)) {
                return i;
            }
        }
        return -1;
    }

    private static TvSlot slot(Show show, int index) {
        return new TvSlot(show.lineup.get(index).label(), index + 1);
    }

    private static View view(Show show) {
        Feedback feedback = show.feedbackEntry == null ? null
                : new Feedback(show.feedbackEntry, iso(show.feedbackFrom), iso(show.feedbackUntil));
        return new View(show.version, List.copyOf(show.lineup), show.current, iso(show.startedAt), iso(show.endsAt),
                show.blank, iso(show.startsAt), feedback, show.finished);
    }

    private static String iso(Instant instant) {
        return instant == null ? null : instant.toString();
    }

    private static int sizeOf(Object value) {
        try {
            return JSON.writeValueAsString(value).getBytes(StandardCharsets.UTF_8).length;
        } catch (JsonProcessingException e) {
            return Integer.MAX_VALUE;
        }
    }

    private static CallException badBody() {
        return new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
    }

    private static CallException full() {
        return new CallException(HttpStatus.BAD_REQUEST, "LINEUP_TOO_LONG");
    }

    private static CallException notOnStage() {
        return new CallException(HttpStatus.CONFLICT, "NOT_ON_STAGE");
    }
}
