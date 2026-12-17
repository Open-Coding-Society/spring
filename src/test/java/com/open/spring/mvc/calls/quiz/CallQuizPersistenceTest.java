package com.open.spring.mvc.calls.quiz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
 * Quiz sets and answer cards through JPA against a real SQLite file, on the tables the initializers create:
 * a set's questions as long JSON text, a class's sets newest first, and one card number per class.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({CallQuizSetTableInitializer.class, CallQuizCardTableInitializer.class, CallQuizPersistenceTest.Config.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CallQuizPersistenceTest {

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
            return Files.createTempFile("call-quiz-test", ".db");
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

    @Autowired private CallQuizSetTableInitializer setTable;
    @Autowired private CallQuizCardTableInitializer cardTable;
    @Autowired private CallQuizSetJpaRepository sets;
    @Autowired private CallQuizCardJpaRepository cards;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        setTable.initialize();
        cardTable.initialize();
        jdbc.execute("DELETE FROM call_quiz_set");
        jdbc.execute("DELETE FROM call_quiz_card");
    }

    private CallQuizSetEntity set(String course, String title, Instant updatedAt, String questions) {
        CallQuizSetEntity set = new CallQuizSetEntity();
        set.setOwnerUid("mort");
        set.setCourse(course);
        set.setTitle(title);
        set.setQuestions(questions);
        set.setStatus("APPROVED");
        set.setCreatedAt(NOW);
        set.setUpdatedAt(updatedAt);
        return sets.save(set);
    }

    private CallQuizCardEntity card(String course, int number, String uid) {
        CallQuizCardEntity card = new CallQuizCardEntity();
        card.setCourse(course);
        card.setCardNumber(number);
        card.setStudentUid(uid);
        card.setCreatedAt(NOW);
        return card;
    }

    @Test
    void theInitializersMakeEveryColumnTheEntitiesRead() {
        assertEquals(List.of("id", "owner_uid", "course", "title", "questions", "status", "approved_by_uid", "created_at",
                "updated_at"), jdbc.queryForList("SELECT name FROM pragma_table_info('call_quiz_set')", String.class));
        assertEquals(List.of("id", "course", "card_number", "student_uid", "created_at"),
                jdbc.queryForList("SELECT name FROM pragma_table_info('call_quiz_card')", String.class));
    }

    @Test
    void aSetKeepsLongQuestionsAndAClassListsItsSetsNewestFirst() {
        String long30 = "[" + String.join(",", java.util.Collections.nCopies(30,
                "{\"text\":\"" + "x".repeat(280) + "\",\"choices\":[\"a\",\"b\",\"c\",\"d\"],\"answer\":1,\"seconds\":20}")) + "]";
        CallQuizSetEntity first = set("CSA", "Arrays", NOW.minusSeconds(60), long30);
        CallQuizSetEntity second = set("CSA", "Loops", NOW, "[]");
        set("CSP", "Lists", NOW, "[]");
        assertEquals(List.of(second.getId(), first.getId()),
                sets.findByCourseOrderByUpdatedAtDesc("CSA").stream().map(CallQuizSetEntity::getId).toList());
        assertEquals(long30, sets.findById(first.getId()).orElseThrow().getQuestions());
    }

    @Test
    void aCardNumberIsOncePerClassAndANewListReplacesTheOld() {
        cards.saveAll(List.of(card("CSA", 1, "ada"), card("CSA", 2, "niko"), card("CSP", 1, "grace")));
        assertThrows(DataAccessException.class, () -> cards.saveAll(List.of(card("CSA", 1, "eve"))));
        assertEquals(List.of(1, 2), cards.findByCourseOrderByCardNumberAsc("CSA").stream()
                .map(CallQuizCardEntity::getCardNumber).toList());
        assertEquals(2, cards.deleteByCourse("CSA"));
        assertEquals(1, cards.count());
    }
}
