package com.open.spring.mvc.calls.guests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.security.CallKeys;

/**
 * Invites through JPA against a real SQLite file, on the table the initializer creates: the lookup by
 * hash, the room's list, the night's clean-up, and that a hash is never stored twice.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({CallGuestInviteTableInitializer.class, CallGuestPersistenceTest.Config.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CallGuestPersistenceTest {

    private static final Path DATABASE = createDatabaseFile();
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    @DynamicPropertySource
    static void sqlite(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + DATABASE + "?journal_mode=WAL");
        registry.add("spring.datasource.driver-class-name", () -> "org.sqlite.JDBC");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.community.dialect.SQLiteDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    }

    private static Path createDatabaseFile() {
        try {
            return Files.createTempFile("call-guests-test", ".db");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterAll
    static void deleteDatabase() throws IOException {
        Files.deleteIfExists(DATABASE);
        Files.deleteIfExists(Path.of(DATABASE + "-wal"));
        Files.deleteIfExists(Path.of(DATABASE + "-shm"));
    }

    @TestConfiguration
    static class Config {
        @Bean
        CallsProperties callsProperties() {
            CallsProperties properties = new CallsProperties();
            properties.setEnabled(true);
            return properties;
        }
    }

    @Autowired private CallGuestInviteTableInitializer inviteTable;
    @Autowired private CallGuestInviteJpaRepository invites;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        inviteTable.initialize();
        jdbc.execute("DELETE FROM call_guest_invite");
    }

    private CallGuestInviteEntity invite(String token, long roomId, Instant startsAt, Duration length) {
        CallGuestInviteEntity invite = new CallGuestInviteEntity();
        invite.setRoomId(roomId);
        invite.setTokenHash(CallKeys.hash(token));
        invite.setGuestName("Dr. Rao");
        invite.setOrganization("UCSD");
        invite.setStartsAt(startsAt);
        invite.setEndsAt(startsAt.plus(length));
        invite.setCreatedByUid("mort");
        invite.setCreatedAt(NOW);
        return invites.save(invite);
    }

    @Test
    void theInitializerMakesEveryColumnTheEntityReads() {
        assertEquals(List.of("id", "room_id", "token_hash", "guest_name", "organization", "starts_at", "ends_at",
                "created_by_uid", "used_at", "revoked_at", "created_at"),
                jdbc.queryForList("SELECT name FROM pragma_table_info('call_guest_invite')", String.class));
    }

    @Test
    void anInviteIsFoundByItsHashAndListedUntilItEnds() {
        invite("later", 12, NOW.plus(Duration.ofHours(2)), Duration.ofMinutes(30));
        CallGuestInviteEntity soon = invite("soon", 12, NOW.plus(Duration.ofMinutes(5)), Duration.ofMinutes(30));
        invite("done", 12, NOW.minus(Duration.ofHours(2)), Duration.ofMinutes(30));
        invite("elsewhere", 13, NOW, Duration.ofMinutes(30));
        CallGuestInviteEntity revoked = invite("revoked", 12, NOW, Duration.ofMinutes(30));
        revoked.setRevokedAt(NOW);
        invites.save(revoked);

        assertEquals(soon.getId(), invites.findByTokenHash(CallKeys.hash("soon")).orElseThrow().getId());
        assertTrue(invites.findByTokenHash(CallKeys.hash("never")).isEmpty());
        assertEquals(List.of("Dr. Rao (UCSD)", "Dr. Rao (UCSD)"),
                invites.findByRoomIdAndRevokedAtIsNullAndEndsAtAfterOrderByStartsAtAsc(12L, NOW).stream()
                        .map(CallGuestInviteEntity::label).toList());
        assertEquals(soon.getId(),
                invites.findByRoomIdAndRevokedAtIsNullAndEndsAtAfterOrderByStartsAtAsc(12L, NOW).get(0).getId());
    }

    @Test
    void aTokenHashIsStoredOnce() {
        invite("same", 12, NOW, Duration.ofMinutes(30));
        assertThrows(DataAccessException.class, () -> invite("same", 12, NOW, Duration.ofMinutes(30)));
    }

    @Test
    void theCleanUpKeepsInvitesStillToComeAndRecentOnes() {
        invite("old", 12, NOW.minus(Duration.ofDays(9)), Duration.ofMinutes(30));
        invite("recent", 12, NOW.minus(Duration.ofDays(2)), Duration.ofMinutes(30));
        invite("next", 12, NOW.plus(Duration.ofDays(1)), Duration.ofMinutes(30));
        assertEquals(1, invites.deleteFinishedBefore(NOW.minus(Duration.ofDays(7))));
        assertEquals(2, invites.count());
    }
}
