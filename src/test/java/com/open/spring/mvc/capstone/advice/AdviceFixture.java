package com.open.spring.mvc.capstone.advice;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.open.spring.mvc.calls.CallExceptionHandler;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.groups.ClassGroupMembershipService;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.person.Person;

/**
 * Advice receipts over a CallTestStore's people and groups, the advice tables on real SQLite and a GitHub
 * stand-in that answers from fixtures/github-commit.json (or fails as told) and counts its calls.
 */
final class AdviceFixture implements AutoCloseable {

    /**
     * The calls exception handler as it answers once spring-kit adds AdvicePackage to its basePackageClasses.
     * Abstract (made as an anonymous subclass) so a Spring Boot test's component scan never registers it.
     */
    @RestControllerAdvice(basePackageClasses = AdvicePackage.class)
    abstract static class AdviceRefusals extends CallExceptionHandler {
        AdviceRefusals(CallTestStore calls) {
            super(new org.springframework.beans.factory.support.StaticListableBeanFactory(
                    java.util.Map.of("callsProperties", calls.properties)).getBeanProvider(
                            com.open.spring.mvc.calls.CallsProperties.class));
        }
    }

    /** GitHub as the tests want it: the fixture's commits, or a failure. */
    static final class StubGitHub implements AdviceGitHub {
        final List<String> asked = new ArrayList<>();
        RuntimeException failure;
        List<Commit> commits = fixtureCommits();

        @Override
        public List<Commit> latestCommits(String repo, int max) {
            asked.add(repo);
            if (failure != null) {
                throw failure;
            }
            return commits.subList(0, Math.min(max, commits.size()));
        }
    }

    final CallTestStore calls = new CallTestStore();
    final AdviceProperties properties = new AdviceProperties();
    final StubGitHub gitHub = new StubGitHub();
    final AdviceStore store;
    final AdviceService service;
    final MockMvc mvc;
    private final SingleConnectionDataSource dataSource;

    AdviceFixture() {
        Person s1 = calls.person(1, "callstudent1", "ROLE_USER", "ROLE_STUDENT");
        Person s2 = calls.person(2, "callstudent2", "ROLE_USER", "ROLE_STUDENT");
        Person mentor = calls.person(3, "callmentor", "ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
        calls.person(4, "callteacher", "ROLE_USER", "ROLE_TEACHER");
        calls.person(5, "callmentor2", "ROLE_USER", "ROLE_MENTOR");
        Person s3 = calls.person(7, "callstudent3", "ROLE_USER", "ROLE_STUDENT");
        Person s4 = calls.person(8, "callstudent4", "ROLE_USER", "ROLE_STUDENT");
        calls.group(12, "OCS Comm and Cap", s1, s2, mentor);
        calls.group(13, "Jarvis3000", s3, s4, mentor);

        dataSource = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        new AdviceTableInitializer(jdbc, calls.properties).initialize();
        store = new AdviceStore(jdbc);
        MentorAccess mentors = new MentorAccess(calls.groups,
                new ClassGroupMembershipService(calls.groups, calls.people, calls.courses));
        service = new AdviceService(store, gitHub, new AdviceGitHubBudget(properties, calls.scheduler.clock), properties,
                calls.groups, mentors, calls.scheduler.clock);
        if (AnnotatedElementUtils.findMergedAnnotation(AdviceRefusals.class, RestControllerAdvice.class) == null) {
            throw new IllegalStateException("the test advice lost its annotation");
        }
        mvc = MockMvcBuilders.standaloneSetup(new AdviceApiRestController(calls.controller(), service))
                .setControllerAdvice(new AdviceRefusals(calls) {
                })
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
    }

    static String fixtureJson() {
        try (InputStream in = AdviceFixture.class.getResourceAsStream("/fixtures/github-commit.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static List<AdviceGitHub.Commit> fixtureCommits() {
        return GitHubCommitsClient.parse(fixtureJson());
    }

    @Override
    public void close() {
        dataSource.destroy();
    }
}
