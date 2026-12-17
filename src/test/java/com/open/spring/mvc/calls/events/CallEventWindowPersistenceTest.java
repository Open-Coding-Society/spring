package com.open.spring.mvc.calls.events;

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

/**
 * Event windows through JPA against a real SQLite file, on the table the initializer creates: the lookups the
 * windows routes and the join rule make, one window per event page per room, and the clean-up of old windows.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({CallEventWindowTableInitializer.class, CallEventWindowPersistenceTest.Config.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CallEventWindowPersistenceTest {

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
            return Files.createTempFile("call-event-windows-test", ".db");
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

    @Autowired private CallEventWindowTableInitializer initializer;
    @Autowired private CallEventWindowJpaRepository windows;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        initializer.initialize();
        jdbc.execute("DELETE FROM call_event_window");
    }

    private CallEventWindowEntity window(long room, String key, Instant startsAt, Duration length) {
        CallEventWindowEntity row = new CallEventWindowEntity();
        row.setCallRoomId(room);
        row.setSourceKey(key);
        row.setTitle("Demo Day");
        row.setStartsAt(startsAt);
        row.setEndsAt(startsAt.plus(length));
        row.setTimezone("America/Los_Angeles");
        row.setCreatedByUid("callteacher");
        row.setUpdatedAt(NOW);
        return windows.save(row);
    }

    @Test
    void aRoomsWindowsAreReadByStartAndFoundByTheirEventPage() {
        CallEventWindowEntity later = window(7, "/events/booth-night/", NOW.plus(Duration.ofDays(2)), Duration.ofHours(2));
        CallEventWindowEntity sooner = window(7, "/events/demo-day/", NOW.plus(Duration.ofDays(1)), Duration.ofHours(2));
        window(8, "/events/demo-day/", NOW, Duration.ofHours(2));

        assertEquals(List.of(sooner.getId(), later.getId()),
                windows.findByCallRoomIdOrderByStartsAtAsc(7L).stream().map(CallEventWindowEntity::getId).toList());
        CallEventWindowEntity found = windows.findByCallRoomIdAndSourceKey(7L, "/events/demo-day/").orElseThrow();
        assertEquals(sooner.getId(), found.getId());
        assertEquals(sooner.getStartsAt(), found.getStartsAt());
        assertEquals("America/Los_Angeles", found.getTimezone());
        assertTrue(windows.findByIdAndCallRoomId(sooner.getId(), 7L).isPresent());
        assertTrue(windows.findByIdAndCallRoomId(sooner.getId(), 8L).isEmpty(), "a window is only found through its own room");
    }

    @Test
    void anEventPageHasOneWindowPerRoom() {
        window(7, "/events/demo-day/", NOW, Duration.ofHours(2));
        window(8, "/events/demo-day/", NOW, Duration.ofHours(2));

        assertThrows(DataAccessException.class, () -> window(7, "/events/demo-day/", NOW.plusSeconds(60), Duration.ofHours(2)));
    }

    @Test
    void oldWindowsAreDeletedOnlyFromTheRoomBeingSaved() {
        CallEventWindowEntity old = window(7, "/events/fall-showcase/", NOW.minus(Duration.ofDays(60)), Duration.ofHours(2));
        CallEventWindowEntity recent = window(7, "/events/demo-day/", NOW.minus(Duration.ofDays(3)), Duration.ofHours(2));
        CallEventWindowEntity elsewhere = window(8, "/events/fall-showcase/", NOW.minus(Duration.ofDays(60)), Duration.ofHours(2));

        windows.deleteByCallRoomIdAndEndsAtBefore(7L, NOW.minus(Duration.ofDays(30)));

        assertTrue(windows.findById(old.getId()).isEmpty());
        assertEquals(List.of(recent.getId(), elsewhere.getId()),
                windows.findAll().stream().map(CallEventWindowEntity::getId).sorted().toList());
    }
}
