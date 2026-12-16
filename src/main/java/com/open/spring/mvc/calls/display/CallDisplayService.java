package com.open.spring.mvc.calls.display;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallMedia;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.calls.CallScreenGroup;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

/**
 * The room display's list of shared screens: up to calls.display.max-shown, in the order moderators
 * picked them, each shown only once its presenter tapped Allow (calls.display.consent=ASK_FIRST, the
 * only value). Show, show-only and the stage all go through ask(), so every show asks again; Hide, the
 * presenter's "Take my screen off", their leaving and the call ending take the screen off and clear the
 * Allow. Under Galène an allowed presenter gets a pass into the room's screen subgroup (CallScreenGroup),
 * which is what TVs watch, and is sent out of it when the screen comes off; a mesh call keeps and
 * publishes the same list, but its video needs Galène.
 */
@Service
public class CallDisplayService {

    /** POST .../display/allow's answer: the presenter's pass into the screen subgroup, or null under mesh. */
    public record Allowed(CallTokenService.JoinToken pass) {
    }

    static final String HIDDEN = "HIDDEN";

    private final CallRoomService rooms;
    private final CallPresence presence;
    private final CallDirectory directory;
    private final CallMedia media;
    private final CallTokenService tokens;
    private final CallsProperties properties;
    private final CallPolicySettings policy;

    public CallDisplayService(CallRoomService rooms, CallPresence presence, CallDirectory directory, CallMedia media,
            CallTokenService tokens, CallsProperties properties, CallPolicySettings policy) {
        this.rooms = rooms;
        this.presence = presence;
        this.directory = directory;
        this.media = media;
        this.tokens = tokens;
        this.properties = properties;
        this.policy = policy;
    }

    /**
     * A moderator puts this person's screen on the display beside the others: 404 PARTICIPANT_NOT_FOUND
     * unless they are in the call, 409 DISPLAY_FULL at calls.display.max-shown. The presenter is asked;
     * only a moderator showing their own screen, who isn't a minor, skips the ask.
     */
    public void show(Person moderator, long callId, String identity) {
        CallRoomEntity room = roomFor(moderator, callId);
        CallPresence.Show result = presence.show(room.getRoomName(), identity, showsOwn(moderator, identity),
                properties.getDisplay().getMaxShown());
        answer(result);
        directory.publish(room.getRoomName());
    }

    /** As show, in place of every screen on the display; the others come off and their Allow is cleared. */
    public void showOnly(Person moderator, long callId, String identity) {
        CallRoomEntity room = roomFor(moderator, callId);
        CallPresence.ShowOnly result = presence.showOnly(room.getRoomName(), identity, showsOwn(moderator, identity));
        answer(result.result());
        result.removed().forEach(off -> sendOut(room.getRoomName(), off));
        directory.publish(room.getRoomName());
    }

    /** Takes this person's screen off the display, which clears their Allow. The envelope goes out either way. */
    public void hide(Person moderator, long callId, String identity) {
        CallRoomEntity room = roomFor(moderator, callId);
        takeOff(room.getRoomName(), identity);
    }

    /**
     * The one ask path for features that put a screen on the display (the stage): the presenter is asked
     * and their screen shows once they tap Allow. With only, it replaces every other screen. Returns what
     * happened; the caller has already checked who may ask.
     */
    public CallPresence.Show ask(String roomName, String identity, boolean only) {
        CallPresence.Show result;
        if (only) {
            CallPresence.ShowOnly done = presence.showOnly(roomName, identity, false);
            done.removed().forEach(off -> sendOut(roomName, off));
            result = done.result();
        } else {
            result = presence.show(roomName, identity, false, properties.getDisplay().getMaxShown());
        }
        directory.publish(roomName);
        return result;
    }

    /** Takes this person's screen off the display (a feature's, or a moderator's Hide), clearing their Allow. */
    public void takeOff(String roomName, String identity) {
        if (presence.hide(roomName, identity)) {
            sendOut(roomName, identity);
        }
        directory.publish(roomName);
    }

    /**
     * The presenter taps Allow on the ask: 404 NOT_ASKED unless a moderator asked to show their screen.
     * Asking again after Allow is fine (a new pass after a dropped connection).
     */
    public Allowed allow(Person person, long callId) {
        CallRoomEntity room = rooms.find(person, callId);
        String roomName = room.getRoomName();
        CallParticipant self = tokens.participant(person);
        if (!presence.allow(roomName, self.identity())) {
            throw new CallException(HttpStatus.NOT_FOUND, "NOT_ASKED");
        }
        directory.publish(roomName);
        if (properties.isMesh()) {
            return new Allowed(null);
        }
        return new Allowed(tokens.screenPass(roomName, self.identity(), List.of("present")));
    }

    /** The presenter says Not now, or takes their own screen off: always 204, also when it wasn't on. */
    public void leave(Person person, long callId) {
        CallRoomEntity room = rooms.find(person, callId);
        takeOff(room.getRoomName(), tokens.participant(person).identity());
    }

    // A moderator showing their own screen, who isn't a minor, is the presenter already: nobody to ask.
    private boolean showsOwn(Person moderator, String identity) {
        return tokens.participant(moderator).identity().equals(identity) && !CallRoles.isMinor(moderator);
    }

    private static void answer(CallPresence.Show result) {
        switch (result) {
            case NOT_PRESENT -> throw new CallException(HttpStatus.NOT_FOUND, "PARTICIPANT_NOT_FOUND");
            case FULL -> throw new CallException(HttpStatus.CONFLICT, "DISPLAY_FULL");
            default -> {
                // shown or asked
            }
        }
    }

    // The presenter's connection into the screen subgroup goes; under mesh there is none.
    private void sendOut(String roomName, String identity) {
        media.kick(CallScreenGroup.of(roomName), identity, HIDDEN);
    }

    private CallRoomEntity roomFor(Person moderator, long callId) {
        if (policy.getModeratorRoles().stream().noneMatch(moderator::hasRole)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_MODERATOR");
        }
        CallRoomEntity room = rooms.find(moderator, callId);
        if (!properties.isMediaConfigured()) {
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE");
        }
        return room;
    }
}
