package com.open.spring.mvc.calls.pairing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.open.spring.mvc.calls.CallConnectionService;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallState;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.kit.CallKit;
import com.open.spring.mvc.calls.security.CallRateLimits;

/**
 * POST /api/calls/displays/pass, what a TV asks every few seconds with its key: whether a teacher has typed
 * its code yet, and once paired, its screen and room. On Galène, a TV that asks to join while its room's
 * call is live gets a watch pass for the room's screen subgroup (no permissions: it can only watch what
 * students allowed). A mesh call has no subgroup, so a TV there is told media "mesh" and gets no pass.
 */
@Service
public class CallDisplayPassService {

    /** The screen a TV is: its id, its name and when its pairing ends. */
    public record ScreenView(long id, String name, Instant expiresAt) {}

    /** The room a TV is paired with, as the TV shows it. */
    public record RoomView(long id, String name, String contextType, boolean live, String media) {}

    /** Waiting: {waiting, codeExpiresAt}. Paired: {waiting, media, screen, room} and, when joining a live Galène call, pass; roomPass is the room device's own pass (camera and mic) when its feature allows it now. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PassAnswer(boolean waiting, Instant codeExpiresAt, String media, ScreenView screen, RoomView room,
            CallTokenService.JoinToken pass, CallTokenService.JoinToken roomPass) {}

    private final CallDisplayClaimService claims;
    private final CallTokenService tokens;
    private final CallPresence presence;
    private final CallDisplayScreens screens;
    private final CallDisplayPolls polls;
    private final CallsProperties properties;
    private final CallKit kit;
    private final Clock clock;

    @Autowired
    public CallDisplayPassService(CallDisplayClaimService claims, CallTokenService tokens,
            CallPresence presence, CallDisplayScreens screens, CallDisplayPolls polls, CallsProperties properties,
            CallKit kit) {
        this(claims, tokens, presence, screens, polls, properties, kit, Clock.systemUTC());
    }

    public CallDisplayPassService(CallDisplayClaimService claims, CallTokenService tokens,
            CallPresence presence, CallDisplayScreens screens, CallDisplayPolls polls, CallsProperties properties,
            CallKit kit, Clock clock) {
        this.claims = claims;
        this.tokens = tokens;
        this.presence = presence;
        this.screens = screens;
        this.polls = polls;
        this.properties = properties;
        this.kit = kit;
        this.clock = clock;
    }

    public PassAnswer pass(String key, boolean join) {
        claims.requirePairing();
        CallDisplayClaimEntity claim = claims.usable(key).orElseThrow(CallDisplayPassService::unpaired);
        Instant now = clock.instant();
        Duration wait = polls.pass(claim.getId(), now);
        if (!wait.isZero()) {
            throw new CallException(HttpStatus.TOO_MANY_REQUESTS, "SLOW_DOWN", CallRateLimits.retryAfterSeconds(wait));
        }
        if (claim.isWaiting(now)) {
            return new PassAnswer(true, claim.getCodeExpiresAt(), null, null, null, null, null);
        }
        CallRoomEntity room = claims.roomOf(claim).orElseThrow(CallDisplayPassService::unpaired);
        String media = properties.mediaName();
        boolean live = room.getState() == CallState.LIVE;
        ScreenView screen = screenOf(claim, room);
        RoomView roomView = new RoomView(room.getId(), room.getTitle(), room.getContextType().name(), live, media);
        CallTokenService.JoinToken roomPass = join && live ? kit.displayRoomPasses().stream()
                .map(source -> source.roomPassFor(claim.getId(), room)).flatMap(Optional::stream).findFirst().orElse(null) : null;
        if (properties.isMesh() || !join || !live) {
            return new PassAnswer(false, null, media, screen, roomView, null, roomPass);
        }
        String identity = claims.identityOf(claim);
        screens.remember(identity, claim.getId());
        presence.rememberDisplay(identity);
        return new PassAnswer(false, null, media, screen, roomView,
                tokens.screenPass(room.getRoomName(), identity, List.of()), roomPass);
    }

    static ScreenView screenOf(CallDisplayClaimEntity claim, CallRoomEntity room) {
        String name = claim.getName() == null ? room.getTitle() : claim.getName();
        return new ScreenView(claim.getId(), name, claim.getExpiresAt());
    }

    static CallException unpaired() {
        return new CallException(HttpStatus.UNAUTHORIZED, CallConnectionService.UNPAIRED);
    }
}
