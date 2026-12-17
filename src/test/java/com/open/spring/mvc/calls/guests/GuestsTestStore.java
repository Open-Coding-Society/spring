package com.open.spring.mvc.calls.guests;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.SerializationFeature;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.calls.security.TrustedClientAddress;

/**
 * Guest speakers and booth guests over a CallTestStore: the call_guest_invite and call_guest_code tables
 * as in-memory rows behind Mockito repositories that answer as the database would (CallGuestPersistenceTest
 * runs the real queries on SQLite), the guest services wired as Spring wires them, both switches on, and the
 * join rule, the guests section, the booth pass guard and the guest names in the store's kit.
 */
public final class GuestsTestStore {

    public static final String ORIGIN = "http://localhost:4500";

    public final CallTestStore calls;
    public final CallGuestProperties settings = new CallGuestProperties();
    public final CallGuestInviteJpaRepository inviteTable = mock(CallGuestInviteJpaRepository.class);
    public final CallGuestCodeJpaRepository codeTable = mock(CallGuestCodeJpaRepository.class);
    public final TrustedClientAddress addresses = new TrustedClientAddress(List.of("127.0.0.1", "::1"));
    public final CallGuestLimits limits;
    public final CallGuestInvites invites;
    public final CallGuestSpeakers speakers;
    public final CallGuestCodes codes;
    public final CallGuestMeshKeyRoute meshKeys;
    public final CallGuestCodeKeyRoute codeKeys;
    private final Map<Long, CallGuestInviteEntity> inviteRows = new LinkedHashMap<>();
    private final Map<Long, CallGuestCodeEntity> codeRows = new LinkedHashMap<>();
    private long nextInvite = 1;
    private long nextCode = 1;

    public GuestsTestStore(CallTestStore calls) {
        this.calls = calls;
        settings.setSpeakersEnabled(true);
        settings.setWatchEnabled(true);
        tablesAnswerAsTheDatabaseWould();
        limits = new CallGuestLimits(calls.limits, addresses);
        invites = new CallGuestInvites(inviteTable, calls.service, calls.rooms, calls.properties, calls.policy, settings,
                calls.scheduler.clock);
        speakers = new CallGuestSpeakers(invites, calls.presence, calls.rules, calls.supervisor, calls.transport(),
                calls.directory, calls.properties, calls.policy, settings, calls.scheduler, () -> calls.mesh,
                calls.scheduler.clock);
        codes = new CallGuestCodes(codeTable, calls.service, calls.rooms, calls.tokens, calls.presence, calls.rules,
                calls.transport(), calls.directory, calls.properties, calls.policy, settings, calls.scheduler,
                calls.scheduler.clock);
        meshKeys = new CallGuestMeshKeyRoute(speakers, calls.properties, settings);
        codeKeys = new CallGuestCodeKeyRoute(codes, calls.properties, settings);
        calls.with(new CallGuestJoinRule(speakers)).with(new CallGuestSection(speakers)).with(new CallBoothPassGuard(codes))
                .with(new CallGuestNames(speakers));
    }

    public MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(
                        new CallGuestRestController(calls.controller(), invites, speakers, limits),
                        new CallGuestMeshRestController(calls.controller(), speakers, limits),
                        new CallGuestCodeRestController(calls.controller(), codes, limits))
                .setControllerAdvice(calls.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json()
                        .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build()))
                .build();
    }

    /** A request from an OCS page, as the call pages send it. */
    public static MockHttpServletRequestBuilder fromPage(MockHttpServletRequestBuilder request) {
        return request.header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON);
    }

    /** What the key filter makes of a valid guest key or door code: the route's role and principal. */
    public static UsernamePasswordAuthenticationToken guestKey(String principal) {
        return UsernamePasswordAuthenticationToken.authenticated(principal, null,
                List.of(new SimpleGrantedAuthority(CallRoles.GUEST)));
    }

    /** A teacher connected to the room, as the media reports it. */
    public CallParticipant teacherIn(String roomName, String uid) {
        CallParticipant teacher = new CallParticipant(CallTestStore.identityOf(uid), uid, Set.of(CallRoles.TEACHER));
        calls.presence.rememberPass(teacher);
        calls.presence.joined(roomName, "c-" + uid, teacher);
        return teacher;
    }

    /** A student connected to the room. */
    public CallParticipant studentIn(String roomName, String uid) {
        CallParticipant student = new CallParticipant(CallTestStore.identityOf(uid), uid, Set.of(CallRoles.STUDENT));
        calls.presence.rememberPass(student);
        calls.presence.joined(roomName, "c-" + uid, student);
        return student;
    }

    public List<CallGuestInviteEntity> invites() {
        return List.copyOf(inviteRows.values());
    }

    public List<CallGuestCodeEntity> codes() {
        return List.copyOf(codeRows.values());
    }

    // The repositories' queries over the rows, as the database answers them.
    private void tablesAnswerAsTheDatabaseWould() {
        when(inviteTable.save(any(CallGuestInviteEntity.class))).thenAnswer(call -> {
            CallGuestInviteEntity invite = call.getArgument(0);
            if (invite.getId() == null) {
                if (inviteRows.values().stream().anyMatch(row -> row.getTokenHash().equals(invite.getTokenHash()))) {
                    throw new org.springframework.dao.DataIntegrityViolationException("UNIQUE constraint failed: token_hash");
                }
                invite.setId(nextInvite++);
            }
            inviteRows.put(invite.getId(), invite);
            return invite;
        });
        when(inviteTable.findById(anyLong())).thenAnswer(call -> Optional.ofNullable(inviteRows.get(call.<Long>getArgument(0))));
        when(inviteTable.findByTokenHash(anyString())).thenAnswer(call -> inviteRows.values().stream()
                .filter(row -> row.getTokenHash().equals(call.getArgument(0))).findFirst());
        when(inviteTable.findByRoomIdAndRevokedAtIsNullAndEndsAtAfterOrderByStartsAtAsc(anyLong(), any()))
                .thenAnswer(call -> inviteRows.values().stream()
                        .filter(row -> row.getRoomId().equals(call.getArgument(0)) && row.getRevokedAt() == null
                                && row.getEndsAt().isAfter(call.getArgument(1)))
                        .sorted(Comparator.comparing(CallGuestInviteEntity::getStartsAt))
                        .toList());
        when(inviteTable.deleteFinishedBefore(any())).thenAnswer(call -> {
            Instant cutoff = call.getArgument(0);
            List<Long> finished = new ArrayList<>();
            inviteRows.values().forEach(row -> {
                if (row.getEndsAt().isBefore(cutoff) || (row.getRevokedAt() != null && row.getRevokedAt().isBefore(cutoff))) {
                    finished.add(row.getId());
                }
            });
            finished.forEach(inviteRows::remove);
            return finished.size();
        });

        when(codeTable.save(any(CallGuestCodeEntity.class))).thenAnswer(call -> {
            CallGuestCodeEntity code = call.getArgument(0);
            if (code.getId() == null) {
                if (codeRows.values().stream().anyMatch(row -> row.getCodeHash().equals(code.getCodeHash()))) {
                    throw new org.springframework.dao.DataIntegrityViolationException("UNIQUE constraint failed: code_hash");
                }
                code.setId(nextCode++);
            }
            codeRows.put(code.getId(), code);
            return code;
        });
        when(codeTable.findById(anyLong())).thenAnswer(call -> Optional.ofNullable(codeRows.get(call.<Long>getArgument(0))));
        when(codeTable.findByCodeHash(anyString())).thenAnswer(call -> codeRows.values().stream()
                .filter(row -> row.getCodeHash().equals(call.getArgument(0))).findFirst());
        when(codeTable.findByCreatedByUidAndRevokedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(anyString(), any()))
                .thenAnswer(call -> codeRows.values().stream()
                        .filter(row -> row.getCreatedByUid().equals(call.getArgument(0)) && row.getRevokedAt() == null
                                && row.getExpiresAt().isAfter(call.getArgument(1)))
                        .sorted(Comparator.comparing(CallGuestCodeEntity::getCreatedAt).reversed())
                        .toList());
        when(codeTable.deleteFinishedBefore(any())).thenAnswer(call -> {
            Instant cutoff = call.getArgument(0);
            List<Long> finished = new ArrayList<>();
            codeRows.values().forEach(row -> {
                if (row.getExpiresAt().isBefore(cutoff) || (row.getRevokedAt() != null && row.getRevokedAt().isBefore(cutoff))) {
                    finished.add(row.getId());
                }
            });
            finished.forEach(codeRows::remove);
            return finished.size();
        });
    }
}
