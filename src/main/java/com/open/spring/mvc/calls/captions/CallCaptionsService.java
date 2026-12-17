package com.open.spring.mvc.calls.captions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallMedia;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomJpaRepository;
import com.open.spring.mvc.calls.CallRules;
import com.open.spring.mvc.calls.CallState;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.GaleneTokens;
import com.open.spring.mvc.calls.kit.CallServiceIdentities;
import com.open.spring.mvc.calls.kit.CallServiceIdentityKind;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.sharing.CallSeats;
import com.open.spring.mvc.person.Person;

/**
 * Which calls want captions, and the caption bot's pass. A moderator in a Galène call turns captions on
 * (the envelope's captions key tells every page, which shows "Captions are on"); the bot lists those
 * rooms while a supervisor is connected and gets a pass into the call that may only send captions
 * (Galène's "caption" permission). The bot is a service identity, so it leaves with the last
 * supervisor (WAITING_FOR_SUPERVISOR). Captions travel from the bot to the pages over Galène; Spring
 * never sees or keeps what was said.
 */
@Service
public class CallCaptionsService {

    /** POST /api/calls/{id}/captions. tv: show them on the room TV, sent from this moderator's page. */
    public record Request(Boolean on, String language, Boolean tv) {
    }

    /** A call's captions as its pages read them. */
    public record View(boolean on, String language, boolean tv) {
    }

    // A call's captions: the language, and whether (and from whose page) the room TV gets the lines.
    private record Captioning(String language, boolean tv, String tvSender) {
    }

    /** The longest caption line a page forwards to the TV. */
    public static final int MAX_TV_LINE = 300;

    /** A room the bot should caption: GET /api/calls/captions/rooms. */
    public record Room(long callId, String language) {
    }

    /** The caption bot's kind of pass. */
    static final CallServiceIdentityKind BOT = new CallServiceIdentityKind() {
        @Override
        public String kind() {
            return "caption-bot";
        }

        @Override
        public String label() {
            return "Captions";
        }
    };

    private final CallSeats seats;
    private final CallDirectory directory;
    private final CallServiceIdentities services;
    private final CallRules rules;
    private final CallMedia media;
    private final CallRoomJpaRepository rooms;
    private final CallsProperties properties;
    private final CallCaptionsSettings settings;
    private final Map<String, Captioning> byRoom = new ConcurrentHashMap<>();
    private final Map<String, String> botByRoom = new ConcurrentHashMap<>();

    public CallCaptionsService(CallSeats seats, CallDirectory directory, CallServiceIdentities services, CallRules rules,
            CallMedia media, CallRoomJpaRepository rooms, CallsProperties properties, CallCaptionsSettings settings) {
        this.seats = seats;
        this.directory = directory;
        this.services = services;
        this.rules = rules;
        this.media = media;
        this.rooms = rooms;
        this.properties = properties;
        this.settings = settings;
    }

    /**
     * Turns captions on or off for a call. A moderator in the call; 404 CAPTIONS_OFF while the setting is
     * off, 409 CAPTIONS_NEED_GALENE under mesh, 400 LANGUAGE_NOT_OFFERED or invalid_body.
     */
    public View turn(Person person, long callId, Request body) {
        if (!settings.isEnabled()) {
            throw new CallException(HttpStatus.NOT_FOUND, "CAPTIONS_OFF");
        }
        CallSeats.Seat seat = seats.of(person, callId).requireModerator().requireInCall();
        if (body == null || body.on() == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, "invalid_body");
        }
        if (properties.isMesh()) {
            throw new CallException(HttpStatus.CONFLICT, "CAPTIONS_NEED_GALENE");
        }
        String room = seat.roomName();
        if (!body.on()) {
            stop(room);
            directory.publish(room);
            return new View(false, null, false);
        }
        String language = body.language() == null || body.language().isBlank() ? settings.getLanguages().get(0)
                : body.language();
        if (!settings.getLanguages().contains(language)) {
            throw new CallException(HttpStatus.BAD_REQUEST, "LANGUAGE_NOT_OFFERED");
        }
        boolean tv = Boolean.TRUE.equals(body.tv());
        byRoom.put(room, new Captioning(language, tv, tv ? seat.identity() : null));
        directory.publish(room);
        return new View(true, language, tv);
    }

    /**
     * Whether captions are on in a call, for anyone who may join it: the lobby says "Captions are on"
     * before Join. 404 CAPTIONS_OFF while the setting is off, 403 NOT_A_MEMBER.
     */
    public View read(Person person, long callId) {
        if (!settings.isEnabled()) {
            throw new CallException(HttpStatus.NOT_FOUND, "CAPTIONS_OFF");
        }
        Captioning captioning = byRoom.get(seats.of(person, callId).roomName());
        return captioning == null ? new View(false, null, false) : new View(true, captioning.language(), captioning.tv());
    }

    /**
     * The envelope's captions key: {on, language, tv} while captions are on, with tvSender (whose page
     * forwards the lines to the room TV) while they show there; nothing otherwise.
     */
    public Optional<Object> stateFor(CallRoomEntity room) {
        Captioning captioning = byRoom.get(room.getRoomName());
        if (captioning == null) {
            return Optional.empty();
        }
        Map<String, Object> state = new java.util.LinkedHashMap<>();
        state.put("on", true);
        state.put("language", captioning.language());
        state.put("tv", captioning.tv());
        if (captioning.tv()) {
            state.put("tvSender", captioning.tvSender());
        }
        return Optional.of(Collections.unmodifiableMap(state));
    }

    /** The paired TV's captions section: {on, language} while a moderator shows captions on the TV. */
    public Optional<Map<String, Object>> forTv(String roomName) {
        Captioning captioning = settings.isEnabled() ? byRoom.get(roomName) : null;
        return captioning == null || !captioning.tv() ? Optional.empty()
                : Optional.of(Map.of("on", true, "language", captioning.language()));
    }

    /** Whether this identity's page is the one that forwards caption lines to the room TV. */
    public boolean sendsToTv(String roomName, String identity) {
        Captioning captioning = byRoom.get(roomName);
        return captioning != null && captioning.tv() && identity.equals(captioning.tvSender());
    }

    /** The bot's list: live calls with captions on and a supervisor connected. */
    public List<Room> roomsForBot() {
        List<Room> wanted = new ArrayList<>();
        byRoom.forEach((roomName, captioning) -> rooms.findByRoomName(roomName)
                .filter(room -> room.getState() == CallState.LIVE && rules.hasSupervisor(roomName))
                .ifPresent(room -> wanted.add(new Room(room.getId(), captioning.language()))));
        return wanted;
    }

    /**
     * The bot's pass into one call: Galène's caption permission only, as the service identity
     * caption-bot. 409 CAPTIONS_NOT_ON unless captions are on there, WAITING_FOR_SUPERVISOR without a
     * supervisor connected.
     */
    public CallTokenService.JoinToken passFor(long callId) {
        CallRoomEntity room = rooms.findById(callId).orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "CALL_NOT_FOUND"));
        String roomName = room.getRoomName();
        if (!byRoom.containsKey(roomName) || room.getState() != CallState.LIVE) {
            throw new CallException(HttpStatus.CONFLICT, "CAPTIONS_NOT_ON");
        }
        if (!rules.hasSupervisor(roomName)) {
            throw new CallException(HttpStatus.CONFLICT, "WAITING_FOR_SUPERVISOR");
        }
        CallsProperties.Galene galene = properties.getGalene();
        if (properties.isMesh() || !galene.isConfigured()) {
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE");
        }
        CallParticipant bot = services.register(BOT, "captions-" + room.getId());
        botByRoom.put(roomName, bot.identity());
        return new CallTokenService.JoinToken(galene.endpoint(), galene.groupOf(roomName),
                GaleneTokens.pass(properties, bot.identity(), roomName, List.of("caption")),
                properties.getTokenTtlSeconds(), false, CallsProperties.GALENE, null);
    }

    /** A call that ends takes its captions, and the bot's pass, with it. */
    @EventListener
    public void ended(CallEnded event) {
        stop(event.room().getRoomName());
    }

    private void stop(String roomName) {
        byRoom.remove(roomName);
        String bot = botByRoom.remove(roomName);
        if (bot != null) {
            services.forget(bot);
            media.kick(roomName, bot, "CAPTIONS_OFF");
        }
    }
}
