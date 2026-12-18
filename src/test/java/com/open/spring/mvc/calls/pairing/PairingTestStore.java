package com.open.spring.mvc.calls.pairing;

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

import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.SerializationFeature;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.security.TrustedClientAddress;
import com.open.spring.mvc.calls.settings.CallSettingsService;

/**
 * Paired TVs over a CallTestStore: the call_display_claim table as an in-memory map behind a Mockito
 * repository that answers as the database would (CallDisplayClaimPersistenceTest runs the real queries
 * on SQLite), and the pairing services wired as Spring wires them. Pairing is switched on; the pass guard
 * is added to the store's kit, so the call services check a TV's pass as they would in the app.
 */
public final class PairingTestStore {

    public final CallTestStore calls;
    public final CallDisplayClaimJpaRepository table = mock(CallDisplayClaimJpaRepository.class);
    public final TrustedClientAddress addresses = new TrustedClientAddress(List.of("127.0.0.1", "::1"));
    public final CallDisplayScreens screens = new CallDisplayScreens();
    public final CallDisplayPolls polls;
    public final SyncedBeats beats;
    public final CallDisplayRooms pairable;
    public final CallDisplayClaimService claims;
    public final CallDisplayPassService passes;
    public final CallDisplayFeedService feed;
    public final CallDisplayKeyRoute keyRoute;
    private final Map<Long, CallDisplayClaimEntity> rows = new LinkedHashMap<>();
    private long nextId = 1;

    public PairingTestStore(CallTestStore calls) {
        this.calls = calls;
        calls.properties.getDisplay().setPairingEnabled(true);
        tableAnswersAsTheDatabaseWould();
        polls = new CallDisplayPolls(calls.properties);
        beats = new SyncedBeats(calls.properties, calls.scheduler.clock);
        pairable = new CallDisplayRooms(calls.groups, calls.courses, calls.policy);
        claims = new CallDisplayClaimService(table, calls.service, calls.rooms, calls.transport(), calls.presence,
                pairable, screens, polls, calls.properties, calls.policy, calls.scheduler.clock);
        passes = new CallDisplayPassService(claims, calls.tokens, calls.presence, screens, polls,
                calls.properties, calls.kit, calls.scheduler.clock);
        feed = new CallDisplayFeedService(claims, calls.presence, calls.directory, calls.rules, calls.kit,
                new CallSettingsService(calls.properties, calls.kit), beats, screens, polls, calls.properties,
                calls.scheduler.clock);
        keyRoute = new CallDisplayKeyRoute(claims, calls.properties);
        calls.with(new CallDisplayPassGuard(claims));
    }

    /** /api/calls/displays over this store, as Spring wires it. */
    public CallDisplayApiRestController controller() {
        return new CallDisplayApiRestController(calls.controller(), claims, passes, feed, addresses);
    }

    /** MockMvc over the controller, with the calls advice and JSON as Spring Boot writes it (times as ISO text). */
    public MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(controller())
                .setControllerAdvice(calls.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json()
                        .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build()))
                .build();
    }

    public List<CallDisplayClaimEntity> rows() {
        return List.copyOf(rows.values());
    }

    public CallDisplayClaimEntity row(long id) {
        return rows.get(id);
    }

    // The repository's queries over the rows, as the database answers them.
    private void tableAnswersAsTheDatabaseWould() {
        when(table.save(any(CallDisplayClaimEntity.class))).thenAnswer(call -> {
            CallDisplayClaimEntity claim = call.getArgument(0);
            if (claim.getId() == null) {
                if (rows.values().stream().anyMatch(row -> row.getSecretHash().equals(claim.getSecretHash()))) {
                    throw new org.springframework.dao.DataIntegrityViolationException("UNIQUE constraint failed: secret_hash");
                }
                claim.setId(nextId++);
            }
            rows.put(claim.getId(), claim);
            return claim;
        });
        when(table.findById(anyLong())).thenAnswer(call -> Optional.ofNullable(rows.get(call.<Long>getArgument(0))));
        when(table.findBySecretHash(anyString())).thenAnswer(call -> rows.values().stream()
                .filter(claim -> claim.getSecretHash().equals(call.getArgument(0))).findFirst());
        when(table.findByCodeHashAndClaimedAtIsNullAndCodeExpiresAtAfter(anyString(), any())).thenAnswer(call ->
                rows.values().stream().filter(claim -> claim.getCodeHash().equals(call.getArgument(0))
                        && claim.getClaimedAt() == null && claim.getCodeExpiresAt().isAfter(call.getArgument(1))).toList());
        when(table.countByClaimedAtIsNullAndCodeExpiresAtAfter(any())).thenAnswer(call -> rows.values().stream()
                .filter(claim -> claim.getClaimedAt() == null && claim.getCodeExpiresAt().isAfter(call.getArgument(0)))
                .count());
        when(table.findByClaimedByUidAndClaimedAtIsNotNullAndRevokedAtIsNullAndExpiresAtAfterOrderByClaimedAtDesc(anyString(), any()))
                .thenAnswer(call -> active(call.getArgument(1)).stream()
                        .filter(claim -> claim.getClaimedByUid().equals(call.getArgument(0)))
                        .toList());
        when(table.findByClaimedAtIsNotNullAndRevokedAtIsNullAndExpiresAtAfterOrderByClaimedAtDesc(any()))
                .thenAnswer(call -> active(call.getArgument(0)));
        when(table.pair(anyLong(), anyString(), any(), anyString(), any(), any(), any())).thenAnswer(call -> {
            CallDisplayClaimEntity claim = rows.get(call.<Long>getArgument(0));
            Instant now = call.getArgument(5);
            if (claim == null || claim.getClaimedAt() != null || !claim.getCodeExpiresAt().isAfter(now)) {
                return 0;
            }
            claim.setClaimedByUid(call.getArgument(1));
            claim.setContextType(call.getArgument(2));
            claim.setContextKey(call.getArgument(3));
            claim.setName(call.getArgument(4));
            claim.setClaimedAt(now);
            claim.setExpiresAt(call.getArgument(6));
            return 1;
        });
        when(table.deleteFinishedBefore(any())).thenAnswer(call -> {
            Instant cutoff = call.getArgument(0);
            List<Long> finished = new ArrayList<>();
            rows.values().forEach(claim -> {
                boolean revoked = claim.getRevokedAt() != null && claim.getRevokedAt().isBefore(cutoff);
                boolean expired = claim.getExpiresAt() != null && claim.getExpiresAt().isBefore(cutoff);
                boolean unused = claim.getClaimedAt() == null && claim.getCodeExpiresAt().isBefore(cutoff);
                if (revoked || expired || unused) {
                    finished.add(claim.getId());
                }
            });
            finished.forEach(rows::remove);
            return finished.size();
        });
    }

    private List<CallDisplayClaimEntity> active(Instant now) {
        return rows.values().stream()
                .filter(claim -> claim.getClaimedAt() != null && claim.getRevokedAt() == null
                        && claim.getExpiresAt().isAfter(now))
                .sorted(Comparator.comparing(CallDisplayClaimEntity::getClaimedAt).reversed())
                .toList();
    }
}
