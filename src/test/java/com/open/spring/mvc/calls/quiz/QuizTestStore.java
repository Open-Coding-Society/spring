package com.open.spring.mvc.calls.quiz;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
 * Quizzes over a CallTestStore: the call_quiz_set table as in-memory rows behind a Mockito repository that
 * answers as the database would (CallQuizPersistenceTest runs the real queries on SQLite), the quiz services
 * wired as Spring wires them, and the quiz's room and feed sections in the kit.
 */
public final class QuizTestStore {

    public static final String ORIGIN = "http://localhost:4500";

    public final CallTestStore calls;
    public final CallQuizProperties settings = new CallQuizProperties();
    public final CallQuizSetJpaRepository setTable = mock(CallQuizSetJpaRepository.class);
    public final CallQuizTeams teams;
    public final CallQuizSets sets;
    public final CallQuizService runs;
    private final Map<Long, CallQuizSetEntity> setRows = new LinkedHashMap<>();
    private long nextSet = 1;

    public QuizTestStore(CallTestStore calls) {
        this.calls = calls;
        tablesAnswerAsTheDatabaseWould();
        teams = new CallQuizTeams(calls.groups, calls.courses);
        sets = new CallQuizSets(setTable, teams, calls.courses, settings, calls.scheduler.clock);
        runs = new CallQuizService(sets, teams, calls.service, calls.directory, calls.policy, settings, calls.scheduler,
                calls.scheduler.clock);
        calls.with(new CallQuizSection(runs)).with(new CallQuizFeedSection(runs));
    }

    public MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(new CallQuizRestController(calls.controller(), sets, runs))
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
    }
}
