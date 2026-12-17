package com.open.spring.mvc.calls.sharing;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;

/**
 * Who someone is in one call, for the in-call tools' routes (captions, pointer, code, room notes, video):
 * the room (403 NOT_A_MEMBER for anyone who may not join it, 404 CALL_NOT_FOUND), their identity in the
 * call, whether they are connected to it now, and whether they moderate it.
 */
@Component
public class CallSeats {

    /** A person's place in a call. role is what a room TV may show for them: never a name. */
    public record Seat(Person person, CallRoomEntity room, String identity, boolean moderator, boolean inCall) {

        public String roomName() {
            return room.getRoomName();
        }

        /** "teacher", "mentor" or "student": the role a TV labels a pointer, a stroke or a video with. */
        public String role() {
            if (CallRoles.isStaff(person)) {
                return "teacher";
            }
            return CallRoles.isMentor(person) ? "mentor" : "student";
        }

        /** 403 NOT_IN_CALL unless they are connected to the call now. */
        public Seat requireInCall() {
            if (!inCall) {
                throw new CallException(HttpStatus.FORBIDDEN, "NOT_IN_CALL");
            }
            return this;
        }

        /** 403 NOT_A_MODERATOR unless their roles moderate calls (calls.policy.moderator-roles). */
        public Seat requireModerator() {
            if (!moderator) {
                throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_MODERATOR");
            }
            return this;
        }
    }

    private final CallRoomService rooms;
    private final CallTokenService tokens;
    private final CallPresence presence;
    private final CallPolicySettings policy;

    public CallSeats(CallRoomService rooms, CallTokenService tokens, CallPresence presence, CallPolicySettings policy) {
        this.rooms = rooms;
        this.tokens = tokens;
        this.presence = presence;
        this.policy = policy;
    }

    /** This person's seat in call id; refuses anyone who may not join the room. */
    public Seat of(Person person, long callId) {
        CallRoomEntity room = rooms.find(person, callId);
        String identity = tokens.participant(person).identity();
        boolean moderator = policy.getModeratorRoles().stream().anyMatch(person::hasRole);
        return new Seat(person, room, identity, moderator, presence.isPresent(room.getRoomName(), identity));
    }
}
