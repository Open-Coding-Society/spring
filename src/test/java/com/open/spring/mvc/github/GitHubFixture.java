package com.open.spring.mvc.github;

import java.time.Instant;
import java.util.Map;

import org.springframework.beans.factory.support.StaticListableBeanFactory;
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
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.capstone.advice.AdviceStore;
import com.open.spring.mvc.capstone.advice.AdviceTableInitializer;
import com.open.spring.mvc.groups.ClassGroupMembershipService;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.person.Person;

/**
 * GET /api/github/* over a CallTestStore's people and groups, advice's repo table on real SQLite (where a team
 * saves its repo) and a stand-in GitHub on this machine. OCS Comm and Cap (12) has saved ocs-demo/comm-and-cap;
 * Jarvis3000 (13) has saved nothing.
 */
final class GitHubFixture implements AutoCloseable {

    /**
     * The calls exception handler as it answers once spring-kit adds GitHubPackage to its basePackageClasses.
     * Abstract (made as an anonymous subclass) so a Spring Boot test's component scan never registers it.
     */
    @RestControllerAdvice(basePackageClasses = GitHubPackage.class)
    abstract static class GitHubRefusals extends CallExceptionHandler {
        GitHubRefusals(CallTestStore calls) {
            super(new StaticListableBeanFactory(Map.of("callsProperties", calls.properties))
                    .getBeanProvider(CallsProperties.class));
        }
    }

    final CallTestStore calls = new CallTestStore();
    final GitHubProperties properties = new GitHubProperties();
    final GitHubStub gitHub = new GitHubStub();
    final AdviceStore advice;
    final GitHubTeamRepos teams;
    private final SingleConnectionDataSource dataSource;
    private MockMvc mvc;

    GitHubFixture() {
        Person s1 = calls.person(1, "callstudent1", "ROLE_USER", "ROLE_STUDENT");
        Person s2 = calls.person(2, "callstudent2", "ROLE_USER", "ROLE_STUDENT");
        Person mentor = calls.person(3, "callmentor", "ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
        calls.person(4, "callteacher", "ROLE_USER", "ROLE_TEACHER");
        calls.person(5, "callmentor2", "ROLE_USER", "ROLE_MENTOR");
        Person s3 = calls.person(7, "callstudent3", "ROLE_USER", "ROLE_STUDENT");
        Person s4 = calls.person(8, "callstudent4", "ROLE_USER", "ROLE_STUDENT");
        calls.group(12, "OCS Comm and Cap", s1, s2, mentor);
        calls.group(13, "Jarvis3000", s3, s4);

        dataSource = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        try {
            new AdviceTableInitializer(jdbc, calls.properties).createAdviceTables().run(null);
        } catch (Exception e) {
            throw new IllegalStateException("the advice tables weren't made", e);
        }
        advice = new AdviceStore(jdbc);
        advice.setRepo(12, "ocs-demo/comm-and-cap", "callstudent1", Instant.parse("2026-12-01T17:00:00Z"));
        teams = new GitHubTeamRepos(advice, calls.groups,
                new MentorAccess(calls.groups, new ClassGroupMembershipService(calls.groups, calls.people, calls.courses)));
        if (AnnotatedElementUtils.findMergedAnnotation(GitHubRefusals.class, RestControllerAdvice.class) == null) {
            throw new IllegalStateException("the test advice lost its annotation");
        }
        withToken("");
    }

    /** The reader, budget and cache as Spring makes them, with or without the school's token. */
    GitHubFixture withToken(String token) {
        GitHubApi api = new GitHubApi(gitHub.baseUrl(), token);
        GitHubReader reader = new GitHubReader(properties, api, new GitHubBudget(properties, api.hasToken(), calls.scheduler.clock),
                new GitHubCache(properties, calls.scheduler.clock), calls.scheduler.clock);
        mvc = MockMvcBuilders.standaloneSetup(new GitHubRepoController(calls.controller(), teams, reader))
                .setControllerAdvice(new GitHubRefusals(calls) {
                }, new GitHubExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
        return this;
    }

    MockMvc mvc() {
        return mvc;
    }

    @Override
    public void close() {
        gitHub.close();
        dataSource.destroy();
    }
}
