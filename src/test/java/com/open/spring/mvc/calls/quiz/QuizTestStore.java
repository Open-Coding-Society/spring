package com.open.spring.mvc.calls.quiz;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.SerializationFeature;
import com.open.spring.mvc.calls.CallTestStore;

/**
 * Quizzes over a CallTestStore: the call_quiz_set and call_quiz_card tables as in-memory rows behind
 * Mockito repositories that answer as the database would (CallQuizPersistenceTest runs the real queries on
 * SQLite), the quiz services wired as Spring wires them, and the quiz's room and feed sections in the kit.
 */
public final class QuizTestStore {

    public static final String ORIGIN = "http://localhost:4500";

    public final CallTestStore calls;
    public final CallQuizProperties settings = new CallQuizProperties();
    public final CallQuizSetJpaRepository setTable = mock(CallQuizSetJpaRepository.class);
    public final CallQuizCardJpaRepository cardTable = mock(CallQuizCardJpaRepository.class);
    public final CallQuizTeams teams;
    public final CallQuizSets sets;
    public final CallQuizCards cards;
    public final CallQuizService runs;
    private final Map<Long, CallQuizSetEntity> setRows = new LinkedHashMap<>();
    private final Map<Long, CallQuizCardEntity> cardRows = new LinkedHashMap<>();
    private long nextSet = 1;
    private long nextCard = 1;

    public QuizTestStore(CallTestStore calls) {
        this.calls = calls;
        tablesAnswerAsTheDatabaseWould();
        teams = new CallQuizTeams(calls.groups, calls.courses);
        sets = new CallQuizSets(setTable, teams, calls.courses, settings, calls.scheduler.clock);
        cards = new CallQuizCards(cardTable, teams, calls.people, calls.scheduler.clock);
        runs = new CallQuizService(sets, cards, teams, calls.service, calls.directory, calls.policy, calls.people,
                settings, calls.scheduler, calls.scheduler.clock);
        calls.with(new CallQuizSection(runs)).with(new CallQuizFeedSection(runs));
    }

    public MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(new CallQuizRestController(calls.controller(), sets, runs, cards))
                .setControllerAdvice(calls.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json()
                        .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build()))
                .build();
    }

    public static MockHttpServletRequestBuilder fromPage(MockHttpServletRequestBuilder request) {
        return request.header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON);
    }

    public List<CallQuizSetEntity> sets() {
        return List.copyOf(setRows.values());
    }

    public List<CallQuizCardEntity> cards() {
        return List.copyOf(cardRows.values());
    }

    private void tablesAnswerAsTheDatabaseWould() {
        when(setTable.save(any(CallQuizSetEntity.class))).thenAnswer(call -> {
            CallQuizSetEntity set = call.getArgument(0);
            if (set.getId() == null) {
                set.setId(nextSet++);
            }
            setRows.put(set.getId(), set);
            return set;
        });
        when(setTable.findById(anyLong())).thenAnswer(call -> Optional.ofNullable(setRows.get(call.<Long>getArgument(0))));
        when(setTable.findByCourseOrderByUpdatedAtDesc(anyString())).thenAnswer(call -> setRows.values().stream()
                .filter(set -> set.getCourse().equals(call.getArgument(0)))
                .sorted(Comparator.comparing(CallQuizSetEntity::getUpdatedAt).reversed())
                .toList());
        doAnswer(call -> {
            CallQuizSetEntity set = call.getArgument(0);
            setRows.remove(set.getId());
            return null;
        }).when(setTable).delete(any(CallQuizSetEntity.class));

        when(cardTable.findByCourseOrderByCardNumberAsc(anyString())).thenAnswer(call -> cardRows.values().stream()
                .filter(card -> card.getCourse().equals(call.getArgument(0)))
                .sorted(Comparator.comparing(CallQuizCardEntity::getCardNumber))
                .toList());
        when(cardTable.deleteByCourse(anyString())).thenAnswer(call -> {
            List<Long> gone = new ArrayList<>();
            cardRows.values().forEach(card -> {
                if (card.getCourse().equals(call.getArgument(0))) {
                    gone.add(card.getId());
                }
            });
            gone.forEach(cardRows::remove);
            return gone.size();
        });
        when(cardTable.saveAll(any())).thenAnswer(call -> {
            List<CallQuizCardEntity> saved = new ArrayList<>();
            for (CallQuizCardEntity card : call.<Iterable<CallQuizCardEntity>>getArgument(0)) {
                boolean taken = cardRows.values().stream().anyMatch(row -> row.getCourse().equals(card.getCourse())
                        && row.getCardNumber() == card.getCardNumber());
                if (taken) {
                    throw new org.springframework.dao.DataIntegrityViolationException("UNIQUE constraint failed: course, card_number");
                }
                card.setId(nextCard++);
                cardRows.put(card.getId(), card);
                saved.add(card);
            }
            return saved;
        });
    }
}
