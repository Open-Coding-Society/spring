package com.open.spring.mvc.capstone.advice;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
import com.open.spring.mvc.github.GitHubApi;
import com.open.spring.mvc.github.GitHubBudget;
import com.open.spring.mvc.github.GitHubCache;
import com.open.spring.mvc.github.GitHubProperties;
import com.open.spring.mvc.github.GitHubReader;
import com.open.spring.mvc.github.GitHubStub;
import com.open.spring.mvc.groups.ClassGroupMembershipService;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.person.Person;

/**
 * Advice receipts over a CallTestStore's people and groups, the advice tables on real SQLite and the server's one
 * GitHubReader (its cache and hourly budget, without a token) in front of a GitHub stand-in on this machine that
 * answers every repo's commits from fixtures/github-commit.json (or fails as told) and counts the reads.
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

    /**
     * GitHub as the tests want it, behind the reader: any repo's commits are the fixture's, or the failure a test
     * sets, answered the way GitHub answers it (Limited: 429 with its Retry-After; Unreachable: a 502; NotFound: 404).
     */
    static final class StubGitHub implements AutoCloseable {
        private static final Pattern COMMITS = Pattern.compile("/repos/([^/]+/[^/?]+)/commits\\?.*");

        /** The repos whose commits GitHub was asked for, one entry per request that reached it. */
        final List<String> asked = new CopyOnWriteArrayList<>();
        volatile RuntimeException failure;
        final GitHubStub server = new GitHubStub();

        StubGitHub() {
            server.fallback(this::answer);
        }

        private GitHubStub.Answer answer(GitHubStub.Asked request) {
            Matcher commits = COMMITS.matcher(request.target());
            if (!commits.matches()) {
                return GitHubStub.Answer.notFound();
            }
            asked.add(commits.group(1));
            RuntimeException now = failure;
            if (now instanceof AdviceGitHub.Limited limited) {
                return new GitHubStub.Answer(429, Map.of("Retry-After", String.valueOf(limited.retryAfterSeconds())), null, false);
            }
            if (now instanceof AdviceGitHub.Unreachable) {
                return new GitHubStub.Answer(502, Map.of(), "<html>Bad gateway</html>".getBytes(StandardCharsets.UTF_8), false);
            }
            if (now instanceof AdviceGitHub.NotFound) {
                return GitHubStub.Answer.notFound();
            }
            return new GitHubStub.Answer(200, Map.of(), fixtureJson().getBytes(StandardCharsets.UTF_8), false);
        }

        @Override
        public void close() {
            server.close();
        }
    }

    final CallTestStore calls = new CallTestStore();
    final AdviceProperties properties = new AdviceProperties();
    final GitHubProperties gitHubProperties = new GitHubProperties();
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
        GitHubApi api = new GitHubApi(gitHub.server.baseUrl(), "");
        GitHubReader reader = new GitHubReader(gitHubProperties, api,
                new GitHubBudget(gitHubProperties, api.hasToken(), calls.scheduler.clock),
                new GitHubCache(gitHubProperties, calls.scheduler.clock), calls.scheduler.clock);
        service = new AdviceService(store, new GitHubCommitsClient(reader), properties, calls.groups, mentors,
                calls.scheduler.clock);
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

    @Override
    public void close() {
        gitHub.close();
        dataSource.destroy();
    }
}
