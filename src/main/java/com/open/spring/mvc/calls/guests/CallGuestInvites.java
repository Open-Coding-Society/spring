package com.open.spring.mvc.calls.guests;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomJpaRepository;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.security.CallKeys;
import com.open.spring.mvc.person.Person;

/**
 * The outside line's invites: a moderator of a call invites a guest speaker by name for one talk (at most
 * calls.guests.max-invite-minutes), only after ticking that releases are on file for everyone on camera.
 * The link's token is answered once and only its hash is kept. The guest page reads who the invite is for
 * (info); the doors open a quarter hour before the talk. Everything answers 404 GUESTS_OFF while
 * calls.guests.speakers-enabled is off.
 */
@Service
public class CallGuestInvites {

    /** How early before the talk a guest may join to check their camera and wait. */
    static final Duration DOORS_OPEN = Duration.ofMinutes(15);
    /** Finished invites are kept this long, then the next new invite deletes them. */
    static final Duration KEEP_FINISHED = Duration.ofDays(7);
    static final int MAX_NAME = 60;
    static final int MAX_ORGANIZATION = 80;

    public record InviteRequest(String guestName, String organization, String startsAt, Integer minutes,
            Boolean releasesOnFile) {}

    /** The new invite, with the link's token: the only time it is ever answered. */
    public record InviteCreated(Long id, String token, String guestName, String organization, Instant startsAt,
            Instant endsAt) {}

    /** An invite in a moderator's list: never its token. state is waiting, open or used. */
    public record InviteView(Long id, String guestName, String organization, Instant startsAt, Instant endsAt,
            String state) {}

    /** What the guest page shows before the guest joins. */
    public record InviteInfo(String guestName, String organization, String title, Instant startsAt, Instant endsAt,
            Instant opensAt, String media) {}

    private final CallGuestInviteJpaRepository table;
    private final CallRoomService rooms;
    private final CallRoomJpaRepository roomRows;
    private final CallsProperties properties;
    private final CallPolicySettings policy;
    private final CallGuestProperties guests;
    private final Clock clock;

    @Autowired
    public CallGuestInvites(CallGuestInviteJpaRepository table, CallRoomService rooms, CallRoomJpaRepository roomRows,
            CallsProperties properties, CallPolicySettings policy, CallGuestProperties guests) {
        this(table, rooms, roomRows, properties, policy, guests, Clock.systemUTC());
    }

    CallGuestInvites(CallGuestInviteJpaRepository table, CallRoomService rooms, CallRoomJpaRepository roomRows,
            CallsProperties properties, CallPolicySettings policy, CallGuestProperties guests, Clock clock) {
        this.table = table;
        this.rooms = rooms;
        this.roomRows = roomRows;
        this.properties = properties;
        this.policy = policy;
        this.guests = guests;
        this.clock = clock;
    }

    /** POST /api/calls/{id}/invites. */
    public InviteCreated create(Person person, long callId, InviteRequest body) {
        requireOn();
        CallRoomEntity room = moderated(person, callId);
        if (body == null || !Boolean.TRUE.equals(body.releasesOnFile())) {
            throw new CallException(HttpStatus.BAD_REQUEST, "RELEASES_REQUIRED");
        }
        String name = clean(body.guestName());
        String organization = clean(body.organization());
        Integer minutes = body.minutes();
        if (name.isEmpty() || name.length() > MAX_NAME || organization.length() > MAX_ORGANIZATION
                || minutes == null || minutes < 1 || minutes > guests.getMaxInviteMinutes()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "INVITE_NOT_VALID");
        }
        Instant now = clock.instant();
        Instant startsAt = startOf(body.startsAt(), now);
        table.deleteFinishedBefore(now.minus(KEEP_FINISHED));
        String token = CallGuestKeys.token();
        CallGuestInviteEntity invite = new CallGuestInviteEntity();
        invite.setRoomId(room.getId());
        invite.setTokenHash(CallKeys.hash(token));
        invite.setGuestName(name);
        invite.setOrganization(organization.isEmpty() ? null : organization);
        invite.setStartsAt(startsAt);
        invite.setEndsAt(startsAt.plus(Duration.ofMinutes(minutes)));
        invite.setCreatedByUid(person.getUid());
        invite.setCreatedAt(now);
        CallGuestInviteEntity saved = table.save(invite);
        return new InviteCreated(saved.getId(), token, saved.getGuestName(), saved.getOrganization(), saved.getStartsAt(),
                saved.getEndsAt());
    }

    /** GET /api/calls/{id}/invites: the room's invites still to come or under way. */
    public List<InviteView> list(Person person, long callId) {
        requireOn();
        CallRoomEntity room = moderated(person, callId);
        Instant now = clock.instant();
        return table.findByRoomIdAndRevokedAtIsNullAndEndsAtAfterOrderByStartsAtAsc(room.getId(), now).stream()
                .map(invite -> new InviteView(invite.getId(), invite.getGuestName(), invite.getOrganization(),
                        invite.getStartsAt(), invite.getEndsAt(), stateOf(invite, now)))
                .toList();
    }

    /** DELETE /api/calls/invites/{id}, by a moderator of the invite's room. The revoked invite, to send its guest out. */
    public CallGuestInviteEntity revoke(Person person, long inviteId) {
        requireOn();
        CallGuestInviteEntity invite = table.findById(inviteId)
                .orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "INVITE_EXPIRED"));
        moderated(person, invite.getRoomId());
        if (invite.getRevokedAt() == null) {
            invite.setRevokedAt(clock.instant());
            table.save(invite);
        }
        return invite;
    }

    /** POST /api/calls/guests/invite-info: who an open invite is for. Unknown, over and revoked look the same. */
    public InviteInfo info(String token) {
        requireOn();
        CallGuestInviteEntity invite = open(token);
        CallRoomEntity room = roomOf(invite);
        return new InviteInfo(invite.getGuestName(), invite.getOrganization(), room.getTitle(), invite.getStartsAt(),
                invite.getEndsAt(), invite.getStartsAt().minus(DOORS_OPEN), properties.mediaName());
    }

    /** The open invite this token is for, or 404 INVITE_EXPIRED. */
    public CallGuestInviteEntity open(String token) {
        if (token == null || token.isBlank() || token.length() > 200) {
            throw new CallException(HttpStatus.NOT_FOUND, "INVITE_EXPIRED");
        }
        return table.findByTokenHash(CallKeys.hash(token.trim()))
                .filter(invite -> invite.isOpen(clock.instant()))
                .orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "INVITE_EXPIRED"));
    }

    /** The invite by id while it is still open. */
    public Optional<CallGuestInviteEntity> openById(long inviteId) {
        return table.findById(inviteId).filter(invite -> invite.isOpen(clock.instant()));
    }

    /** The guest joined: the first time is kept. */
    public void used(CallGuestInviteEntity invite) {
        if (invite.getUsedAt() == null) {
            invite.setUsedAt(clock.instant());
            table.save(invite);
        }
    }

    public CallRoomEntity roomOf(CallGuestInviteEntity invite) {
        return roomRows.findById(invite.getRoomId())
                .orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "INVITE_EXPIRED"));
    }

    public void requireOn() {
        if (!guests.isSpeakersEnabled()) {
            throw new CallException(HttpStatus.NOT_FOUND, "GUESTS_OFF");
        }
    }

    private CallRoomEntity moderated(Person person, long callId) {
        if (policy.getModeratorRoles().stream().noneMatch(person::hasRole)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_MODERATOR");
        }
        return rooms.find(person, callId);
    }

    private static String stateOf(CallGuestInviteEntity invite, Instant now) {
        if (invite.getUsedAt() != null) {
            return "used";
        }
        return now.isBefore(invite.getStartsAt().minus(DOORS_OPEN)) ? "waiting" : "open";
    }

    // No startsAt means now; a time must parse as an ISO instant and not be in the past by more than a minute.
    private static Instant startOf(String startsAt, Instant now) {
        if (startsAt == null || startsAt.isBlank()) {
            return now;
        }
        try {
            Instant at = Instant.parse(startsAt.trim());
            if (at.isBefore(now.minus(Duration.ofMinutes(1)))) {
                throw new CallException(HttpStatus.BAD_REQUEST, "INVITE_NOT_VALID");
            }
            return at;
        } catch (DateTimeParseException e) {
            throw new CallException(HttpStatus.BAD_REQUEST, "INVITE_NOT_VALID");
        }
    }

    // Typed text with control characters left out and the ends trimmed; markup stays text.
    static String clean(String text) {
        return text == null ? "" : text.replaceAll("\\p{Cntrl}", "").strip();
    }
}
