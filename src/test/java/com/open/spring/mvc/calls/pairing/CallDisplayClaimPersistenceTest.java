package com.open.spring.mvc.calls.pairing;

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

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.security.CallKeys;

/**
 * Paired screens through JPA against a real SQLite file, on the table the initializer creates: the
 * one-statement pairing, the lookups a screen's key and a teacher's code make, and the night's clean-up.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({CallDisplayClaimTableInitializer.class, CallDisplayClaimPersistenceTest.Config.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CallDisplayClaimPersistenceTest {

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
            return Files.createTempFile("call-screens-test", ".db");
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

    @Autowired private CallDisplayClaimTableInitializer initializer;
    @Autowired private CallDisplayClaimJpaRepository claims;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        initializer.initialize();
        jdbc.execute("DELETE FROM call_display_claim");
    }

    private CallDisplayClaimEntity waiting(String code, String key, Instant codeExpiresAt) {
        return claims.save(CallDisplayClaimEntity.waiting(CallKeys.hash(code), CallKeys.hash(key),
                NOW.minusSeconds(60), codeExpiresAt));
    }

    @Test
    void theInitializerMakesEveryColumnTheEntityReads() {
        assertEquals(List.of("id", "code_hash", "secret_hash", "code_expires_at", "claimed_by_uid", "context_type",
                "context_key", "name", "claimed_at", "expires_at", "revoked_at", "created_at"),
                jdbc.queryForList("SELECT name FROM pragma_table_info('call_display_claim')", String.class));
    }

    @Test
    void aWaitingCodeIsFoundByItsHashUntilItRunsOut() {
        waiting("K7M2QX", "key-1", NOW.plusSeconds(600));
        waiting("ABCDEF", "key-2", NOW.minusSeconds(1));

        assertEquals(1, claims.findByCodeHashAndClaimedAtIsNullAndCodeExpiresAtAfter(CallKeys.hash("K7M2QX"), NOW).size());
        assertTrue(claims.findByCodeHashAndClaimedAtIsNullAndCodeExpiresAtAfter(CallKeys.hash("ABCDEF"), NOW).isEmpty());
        assertEquals(1, claims.countByClaimedAtIsNullAndCodeExpiresAtAfter(NOW));
        assertTrue(claims.findBySecretHash(CallKeys.hash("key-1")).isPresent());
    }

    @Test
    void aScreenIsPairedOnceEvenWhenTwoTeachersTypeItsCode() {
        CallDisplayClaimEntity screen = waiting("K7M2QX", "key-1", NOW.plusSeconds(600));
        Instant until = NOW.plus(Duration.ofHours(12));

        assertEquals(1, claims.pair(screen.getId(), "mort", CallContextType.GROUP, "12", "Room 210 TV", NOW, until));
        assertEquals(0, claims.pair(screen.getId(), "grace", CallContextType.COURSE, "CSA", null, NOW, until));

        CallDisplayClaimEntity paired = claims.findById(screen.getId()).orElseThrow();
        assertEquals("mort", paired.getClaimedByUid());
        assertEquals("Room 210 TV", paired.getName());
        assertEquals(CallContextType.GROUP, paired.getContextType());
        assertEquals("GROUP", jdbc.queryForObject("SELECT context_type FROM call_display_claim WHERE id = ?",
                String.class, screen.getId()));
        assertEquals(1, claims.findByClaimedAtIsNotNullAndRevokedAtIsNullAndExpiresAtAfterOrderByClaimedAtDesc(NOW).size());
        assertEquals(1, claims.findByClaimedByUidAndClaimedAtIsNotNullAndRevokedAtIsNullAndExpiresAtAfterOrderByClaimedAtDesc(
                "mort", NOW).size());
        assertTrue(claims.findByClaimedByUidAndClaimedAtIsNotNullAndRevokedAtIsNullAndExpiresAtAfterOrderByClaimedAtDesc(
                "grace", NOW).isEmpty());
    }

    @Test
    void aCodeThatRanOutCantBePaired() {
        CallDisplayClaimEntity screen = waiting("K7M2QX", "key-1", NOW.minusSeconds(1));

        assertEquals(0, claims.pair(screen.getId(), "mort", CallContextType.GROUP, "12", null, NOW, NOW.plusSeconds(60)));
    }

    @Test
    void twoScreensNeverShareAKey() {
        waiting("K7M2QX", "key-1", NOW.plusSeconds(600));

        assertThrows(DataAccessException.class, () -> waiting("ABCDEF", "key-1", NOW.plusSeconds(600)));
    }

    @Test
    void theNightsCleanUpKeepsOnlyWhatStillMatters() {
        CallDisplayClaimEntity live = waiting("K7M2QX", "key-1", NOW.plusSeconds(600));
        claims.pair(live.getId(), "mort", CallContextType.GROUP, "12", null, NOW, NOW.plus(Duration.ofHours(12)));
        CallDisplayClaimEntity fresh = waiting("PQRSTU", "key-4", NOW.plusSeconds(600));
        waiting("ABCDEF", "key-2", NOW.minusSeconds(1));
        CallDisplayClaimEntity over = waiting("GHJKMN", "key-3", NOW.plusSeconds(600));
        claims.pair(over.getId(), "mort", CallContextType.GROUP, "12", null, NOW.minusSeconds(7200), NOW.minusSeconds(60));
        CallDisplayClaimEntity unpaired = waiting("VWXYZ2", "key-5", NOW.plusSeconds(600));
        claims.pair(unpaired.getId(), "mort", CallContextType.GROUP, "12", null, NOW, NOW.plus(Duration.ofHours(12)));
        CallDisplayClaimEntity revoked = claims.findById(unpaired.getId()).orElseThrow();
        revoked.setRevokedAt(NOW.minusSeconds(5));
        claims.save(revoked);

        assertEquals(3, claims.deleteFinishedBefore(NOW));

        assertEquals(List.of(live.getId(), fresh.getId()),
                claims.findAll().stream().map(CallDisplayClaimEntity::getId).sorted().toList());
    }
}
