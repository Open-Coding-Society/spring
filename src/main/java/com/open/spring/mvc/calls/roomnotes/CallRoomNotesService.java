package com.open.spring.mvc.calls.roomnotes;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomJpaRepository;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.calls.sharing.CallSeats;
import com.open.spring.mvc.person.Person;

/**
 * The room TV takes notes. A moderator starts them (the envelope's notes key tells every page, which
 * shows "The room TV is taking notes"); a presenter OKs their screen being in them, or withdraws it; the
 * teacher's page takes stills of OK'd screens only and saves them with its headings as one record
 * (notes.md plus its stills). Spring refuses a still of a screen that wasn't OK'd or was withdrawn, keeps
 * the record calls.notes.retention-days and purges it at night. Nothing is recorded or transcribed.
 */
@Service
public class CallRoomNotesService {

    /** A heading the teacher typed, and when. */
    public record Heading(String at, String text) {
    }

    /** A still of a presenter's screen: whose, when, and a data: URL of a PNG, JPEG or WebP image. */
    public record StillRequest(String identity, String at, String image) {
    }

    /** POST /api/calls/{id}/notes/save. */
    public record SaveRequest(List<Heading> headings, List<StillRequest> stills) {
    }

    /** What the start, stop, OK and withdraw routes answer. */
    public record View(boolean running, List<String> ok) {
    }

    /** A saved record: its markdown links its stills as stills/<n>. */
    /** canDelete: whether the reader may delete it (the teacher who saved it, or an admin), so a page offers Delete only then. */
    public record RecordView(long id, String title, String createdAt, int stills, String markdown, boolean canDelete) {
    }

    /** POST /api/calls/{id}/notes/save's answer. */
    public record Saved(long recordId) {
    }

    private static final Logger logger = LoggerFactory.getLogger(CallRoomNotesService.class);

    static final int HEADING_LENGTH = 120;
    static final int STILL_BYTES = 600_000;
    private static final Pattern DATA_URL = Pattern.compile("^data:(image/(?:png|jpeg|webp));base64,([A-Za-z0-9+/=]+)$");

    private record Session(String startedBy, Set<String> ok, Set<String> withdrawn) {
    }

    private final CallSeats seats;
    private final CallDirectory directory;
    private final CallRoomJpaRepository rooms;
    private final CallRoomService roomService;
    private final CallRoomNotesStore store;
    private final CallRoomNotesSettings settings;
    private final CallRoomNotesChat chat;
    private final Clock clock;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    @Autowired
    public CallRoomNotesService(CallSeats seats, CallDirectory directory, CallRoomJpaRepository rooms,
            CallRoomService roomService, CallRoomNotesStore store, CallRoomNotesSettings settings, CallRoomNotesChat chat) {
        this(seats, directory, rooms, roomService, store, settings, chat, Clock.systemUTC());
    }

    public CallRoomNotesService(CallSeats seats, CallDirectory directory, CallRoomJpaRepository rooms,
            CallRoomService roomService, CallRoomNotesStore store, CallRoomNotesSettings settings, CallRoomNotesChat chat,
            Clock clock) {
        this.seats = seats;
        this.directory = directory;
        this.rooms = rooms;
        this.roomService = roomService;
        this.store = store;
        this.settings = settings;
        this.chat = chat;
        this.clock = clock;
    }

    /** Starts notes in a call: a moderator in the call. 404 NOTES_OFF while the setting is off. */
    public View start(Person person, long callId) {
        CallSeats.Seat seat = moderatorIn(person, callId);
        sessions.computeIfAbsent(seat.roomName(),
                room -> new Session(person.getUid(), new LinkedHashSet<>(), ConcurrentHashMap.newKeySet()));
        directory.publish(seat.roomName());
        return view(seat.roomName());
    }

    /** Stops notes without saving them. */
    public View stop(Person person, long callId) {
        CallSeats.Seat seat = moderatorIn(person, callId);
        if (sessions.remove(seat.roomName()) != null) {
            directory.publish(seat.roomName());
        }
        return view(seat.roomName());
    }

    /** A presenter OKs their screen being in the notes. 409 NOTES_WITHDRAWN after they withdrew. */
    public View ok(Person person, long callId) {
        CallSeats.Seat seat = presenterIn(person, callId);
        Session session = running(seat.roomName());
        if (session.withdrawn().contains(seat.identity())) {
            throw new CallException(HttpStatus.CONFLICT, "NOTES_WITHDRAWN");
        }
        synchronized (session) {
            session.ok().add(seat.identity());
        }
        directory.publish(seat.roomName());
        return view(seat.roomName());
    }

    /** A presenter withdraws: their screen stays out of these notes, and a save holding it is refused. */
    public View withdraw(Person person, long callId) {
        CallSeats.Seat seat = presenterIn(person, callId);
        Session session = running(seat.roomName());
        synchronized (session) {
            session.ok().remove(seat.identity());
        }
        session.withdrawn().add(seat.identity());
        directory.publish(seat.roomName());
        return view(seat.roomName());
    }

    /**
     * Saves the notes as one record and ends them. A moderator in the call while notes run (409
     * NOTES_NOT_RUNNING); 403 NOT_OKAYED or 409 NOTES_WITHDRAWN for a still of a screen without its OK;
     * 413 TOO_MANY_STILLS past calls.notes.max-stills; 400 invalid_body.
     */
    public Saved save(Person person, long callId, SaveRequest body) {
        CallSeats.Seat seat = moderatorIn(person, callId);
        Session session = running(seat.roomName());
        if (body == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        List<Heading> headings = body.headings() == null ? List.of() : body.headings();
        List<StillRequest> asked = body.stills() == null ? List.of() : body.stills();
        if (asked.size() > settings.getMaxStills()) {
            throw new CallException(HttpStatus.PAYLOAD_TOO_LARGE, "TOO_MANY_STILLS");
        }
        List<CallRoomNotesStore.Still> stills = new ArrayList<>();
        for (StillRequest still : asked) {
            if (still == null || still.identity() == null) {
                throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
            }
            if (session.withdrawn().contains(still.identity())) {
                throw new CallException(HttpStatus.CONFLICT, "NOTES_WITHDRAWN");
            }
            if (!session.ok().contains(still.identity())) {
                throw new CallException(HttpStatus.FORBIDDEN, "NOT_OKAYED");
            }
            stills.add(decode(still, stills.size() + 1));
        }
        for (Heading heading : headings) {
            if (heading == null || heading.text() == null || heading.text().isBlank()
                    || heading.text().length() > HEADING_LENGTH) {
                throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
            }
        }
        String title = seat.room().getTitle() == null ? "Call notes" : seat.room().getTitle();
        String kept = title.length() > 120 ? title.substring(0, 120) : title;
        long recordId = store.save(seat.room().getId(), kept, person.getUid(), clock.millis(),
                markdown(title, headings, stills), stills);
        sessions.remove(seat.roomName(), session);
        directory.publish(seat.roomName());
        try {
            chat.saved(seat.room(), person, recordId, kept);
        } catch (RuntimeException e) {
            logger.warn("Notes record {} was saved, but its line couldn't be written into the call's chat", recordId, e);
        }
        return new Saved(recordId);
    }

    /** A saved record, for its room's members and staff. */
    public RecordView read(Person person, long recordId) {
        CallRoomNotesStore.Record record = readable(person, recordId);
        return new RecordView(record.id(), record.title(), Instant.ofEpochMilli(record.createdAt()).toString(),
                record.stills(), record.markdown(), mayDelete(person, record));
    }

    /** One still of a record, for the same people. */
    public CallRoomNotesStore.Still still(Person person, long recordId, int position) {
        readable(person, recordId);
        return store.still(recordId, position)
                .orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "STILL_NOT_FOUND"));
    }

    /** Deletes a record: the teacher who saved it, or an admin. */
    public void delete(Person person, long recordId) {
        CallRoomNotesStore.Record record = store.find(recordId)
                .orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "NOTES_NOT_FOUND"));
        if (!mayDelete(person, record)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ALLOWED");
        }
        store.delete(recordId);
    }

    private static boolean mayDelete(Person person, CallRoomNotesStore.Record record) {
        return record.savedBy().equals(person.getUid()) || person.hasRole(CallRoles.ADMIN);
    }

    /** Every night at 03:45 school time: records older than calls.notes.retention-days go. */
    @Scheduled(cron = "0 45 3 * * *", zone = "${calls.school-timezone:America/Los_Angeles}")
    public int purge() {
        long cutoff = clock.millis() - settings.getRetentionDays() * 86_400_000L;
        return store.purgeBefore(cutoff);
    }

    /** The envelope's notes key: {running: true, ok: [identities whose screens may be in them]}. */
    public Optional<Object> stateFor(CallRoomEntity room) {
        Session session = sessions.get(room.getRoomName());
        if (session == null) {
            return Optional.empty();
        }
        synchronized (session) {
            return Optional.of(Map.of("running", true, "ok", List.copyOf(session.ok())));
        }
    }

    @EventListener
    public void ended(CallEnded event) {
        sessions.remove(event.room().getRoomName());
    }

    private CallSeats.Seat moderatorIn(Person person, long callId) {
        requireOn();
        return seats.of(person, callId).requireModerator().requireInCall();
    }

    private CallSeats.Seat presenterIn(Person person, long callId) {
        requireOn();
        return seats.of(person, callId).requireInCall();
    }

    private void requireOn() {
        if (!settings.isEnabled()) {
            throw new CallException(HttpStatus.NOT_FOUND, "NOTES_OFF");
        }
    }

    private Session running(String roomName) {
        Session session = sessions.get(roomName);
        if (session == null) {
            throw new CallException(HttpStatus.CONFLICT, "NOTES_NOT_RUNNING");
        }
        return session;
    }

    private View view(String roomName) {
        Session session = sessions.get(roomName);
        if (session == null) {
            return new View(false, List.of());
        }
        synchronized (session) {
            return new View(true, List.copyOf(session.ok()));
        }
    }

    private CallRoomNotesStore.Record readable(Person person, long recordId) {
        CallRoomNotesStore.Record record = store.find(recordId)
                .orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "NOTES_NOT_FOUND"));
        boolean member = rooms.findById(record.callRoomId()).map(room -> roomService.canJoin(person, room)).orElse(false);
        if (!member && !CallRoles.isStaff(person)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_MEMBER");
        }
        return record;
    }

    private static CallRoomNotesStore.Still decode(StillRequest still, int position) {
        Matcher matcher = DATA_URL.matcher(still.image() == null ? "" : still.image());
        if (!matcher.matches()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        byte[] image;
        try {
            image = Base64.getDecoder().decode(matcher.group(2));
        } catch (IllegalArgumentException e) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        if (image.length > STILL_BYTES) {
            throw new CallException(HttpStatus.PAYLOAD_TOO_LARGE, "TOO_LARGE");
        }
        return new CallRoomNotesStore.Still(position, millisOf(still.at()), matcher.group(1), image);
    }

    private static long millisOf(String at) {
        try {
            return at == null ? 0 : Instant.parse(at).toEpochMilli();
        } catch (DateTimeParseException e) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
    }

    // notes.md: the room's title, then each heading followed by the stills taken after it, in time order.
    static String markdown(String title, List<Heading> headings, List<CallRoomNotesStore.Still> stills) {
        StringBuilder out = new StringBuilder("# ").append(plain(title)).append("\n");
        List<Object> items = new ArrayList<>();
        Map<Object, Long> at = new LinkedHashMap<>();
        for (Heading heading : headings) {
            items.add(heading);
            at.put(heading, heading.at() == null ? 0 : millisOf(heading.at()));
        }
        for (CallRoomNotesStore.Still still : stills) {
            items.add(still);
            at.put(still, still.takenAt());
        }
        items.sort((a, b) -> Long.compare(at.get(a), at.get(b)));
        for (Object item : items) {
            if (item instanceof Heading heading) {
                out.append("\n## ").append(plain(heading.text())).append("\n");
            } else if (item instanceof CallRoomNotesStore.Still still) {
                out.append("\n![Still ").append(still.position()).append("](stills/").append(still.position()).append(")\n");
            }
        }
        return out.toString();
    }

    // A heading is one line of plain text: no markdown or HTML of its own.
    private static String plain(String text) {
        return text.replaceAll("[\\r\\n]+", " ").replaceAll("([\\\\`*_{}\\[\\]()#+!<>|])", "\\\\$1").trim();
    }
}
