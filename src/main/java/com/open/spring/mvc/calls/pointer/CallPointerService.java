package com.open.spring.mvc.calls.pointer;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.sharing.CallSeats;
import com.open.spring.mvc.person.Person;

/**
 * Whether a call's pointers are muted. A moderator mutes them (POST /api/calls/{id}/pointer/mute) and the
 * envelope's pointer key says so to every page; while muted only moderators point or draw, and the relay
 * refuses everyone else's TV copies.
 */
@Service
public class CallPointerService {

    /** What the mute routes answer. */
    public record View(boolean muted) {
    }

    private final CallSeats seats;
    private final CallDirectory directory;
    private final Set<String> muted = ConcurrentHashMap.newKeySet();

    public CallPointerService(CallSeats seats, CallDirectory directory) {
        this.seats = seats;
        this.directory = directory;
    }

    /** Mutes or unmutes everyone's pointer in a call; a moderator in the call. */
    public View mute(Person person, long callId, boolean mute) {
        CallSeats.Seat seat = seats.of(person, callId).requireModerator().requireInCall();
        boolean changed = mute ? muted.add(seat.roomName()) : muted.remove(seat.roomName());
        if (changed) {
            directory.publish(seat.roomName());
        }
        return new View(mute);
    }

    public boolean isMuted(String roomName) {
        return muted.contains(roomName);
    }

    /** The envelope's pointer key: {muted: true} while muted, nothing otherwise. */
    public Optional<Object> stateFor(CallRoomEntity room) {
        return isMuted(room.getRoomName()) ? Optional.of(Map.of("muted", true)) : Optional.empty();
    }

    @EventListener
    public void ended(CallEnded event) {
        muted.remove(event.room().getRoomName());
    }
}
