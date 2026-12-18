package com.open.spring.mvc.github.brief;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.Map;

import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallState;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.capstone.advice.AdviceStore;
import com.open.spring.mvc.capstone.advice.AdviceTableInitializer;
import com.open.spring.mvc.capstone.andon.CapstoneTeams;
import com.open.spring.mvc.github.GitHubApi;
import com.open.spring.mvc.github.GitHubBudget;
import com.open.spring.mvc.github.GitHubCache;
import com.open.spring.mvc.github.GitHubExceptionHandler;
import com.open.spring.mvc.github.GitHubProperties;
import com.open.spring.mvc.github.GitHubReader;
import com.open.spring.mvc.github.GitHubStub;
import com.open.spring.mvc.github.GitHubTeamRepos;
import com.open.spring.mvc.groups.CapstoneGroupMap;
import com.open.spring.mvc.groups.ClassGroupMembershipService;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.person.Person;

/**
 * GET /api/github/brief/{groupId} and /api/github/radar over a CallTestStore's people and groups, advice's repo
 * table on real SQLite and a stand-in GitHub on this machine. OCS Comm and Cap (12) saved ocs-demo/comm-and-cap and
 * Jarvis3000 (13) ocs-demo/nova; callmentor mentors both. Solo (14) has one student, so its mentor isn't approved
 * there. The clock starts on Sunday 2026-11-22 at noon UTC; the fixtures under github/brief/ are dated around it.
 */
final class GitHubBriefFixture implements AutoCloseable {

    static final String COMM = "/repos/ocs-demo/comm-and-cap";
    static final String NOVA = "/repos/ocs-demo/nova";
    static final String SOLO = "/repos/ocs-demo/solo";
    static final String ORIGIN = "http://localhost:4500";
    private static final String MAP = "{\"/capstone/communication-system/\":\"OCS Comm and Cap\","
            + "\"/capstone/jarvis/\":\"Jarvis3000\",\"/capstone/solo/\":\"Solo\"}";

    final CallTestStore calls = new CallTestStore();
    final GitHubProperties properties = new GitHubProperties();
    final GitHubBriefProperties loop = new GitHubBriefProperties();
    final GitHubStub gitHub = new GitHubStub();
    final AdviceStore advice;
    final GitHubTeamRepos repos;
    final CapstoneTeams teams;
    final MentorAccess mentors;
    private final SingleConnectionDataSource dataSource;
    GitHubBudget budget;
    GitHubReader reader;
    private MockMvc mvc;

    GitHubBriefFixture() {
        Person s1 = calls.person(1, "callstudent1", "ROLE_USER", "ROLE_STUDENT");
        Person s2 = calls.person(2, "callstudent2", "ROLE_USER", "ROLE_STUDENT");
        Person mentor = calls.person(3, "callmentor", "ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
        Person teacher = calls.person(4, "callteacher", "ROLE_USER", "ROLE_TEACHER");
        calls.person(5, "callmentor2", "ROLE_USER", "ROLE_MENTOR");
        Person s3 = calls.person(7, "callstudent3", "ROLE_USER", "ROLE_STUDENT");
        Person s4 = calls.person(8, "callstudent4", "ROLE_USER", "ROLE_STUDENT");
        calls.group(12, "OCS Comm and Cap", s1, s2, mentor);
        calls.group(13, "Jarvis3000", s3, s4, mentor);
        calls.group(14, "Solo", s4, mentor);
        calls.group(20, "CSA", s1, s2, teacher);

        dataSource = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        try {
            new AdviceTableInitializer(jdbc, calls.properties).createAdviceTables().run(null);
        } catch (Exception e) {
            throw new IllegalStateException("the advice tables weren't made", e);
        }
        advice = new AdviceStore(jdbc);
        Instant saved = Instant.parse("2026-11-01T17:00:00Z");
        advice.setRepo(12, "ocs-demo/comm-and-cap", "callstudent1", saved);
        advice.setRepo(13, "ocs-demo/nova", "callstudent3", saved);
        advice.setRepo(14, "ocs-demo/solo", "callstudent4", saved);
        mentors = new MentorAccess(calls.groups, new ClassGroupMembershipService(calls.groups, calls.people, calls.courses));
        repos = new GitHubTeamRepos(advice, calls.groups, mentors);
        teams = new CapstoneTeams(calls.groups, new CapstoneGroupMap(MAP), calls.courses);
        gitHub.fallback(request -> route(request.target()));
        withToken("");
    }

    // The stand-in GitHub: each read the brief and the radar make, by path (the query names since and the page size).
    private static GitHubStub.Answer route(String target) {
        if (target.equals(COMM)) {
            return answer("repo.json");
        }
        if (target.startsWith(COMM + "/commits/main/check-runs")) {
            return answer("check-runs.json");
        }
        if (target.startsWith(COMM + "/commits?")) {
            return answer("commits.json");
        }
        if (target.startsWith(COMM + "/pulls?")) {
            return answer("pulls.json");
        }
        if (target.startsWith(COMM + "/issues?")) {
            return answer("issues.json");
        }
        if (target.equals(NOVA)) {
            return answer("nova-repo.json");
        }
        if (target.startsWith(NOVA + "/pulls?")) {
            return answer("nova-pulls.json");
        }
        if (target.startsWith(NOVA + "/commits/main/check-runs")) {
            return json("{\"total_count\":0,\"check_runs\":[]}");
        }
        if (target.startsWith(NOVA + "/commits?") || target.startsWith(NOVA + "/issues?")) {
            return json("[]");
        }
        if (target.contains("/check-runs")) {
            return answer("check-runs.json");
        }
        return GitHubStub.Answer.notFound();
    }

    static GitHubStub.Answer answer(String fixture) {
        return new GitHubStub.Answer(200, Map.of(), bytes(fixture), false);
    }

    static GitHubStub.Answer json(String body) {
        return new GitHubStub.Answer(200, Map.of(), body.getBytes(java.nio.charset.StandardCharsets.UTF_8), false);
    }

    static byte[] bytes(String fixture) {
        try (InputStream in = GitHubBriefFixture.class.getResourceAsStream("/github/brief/" + fixture)) {
            if (in == null) {
                throw new IllegalArgumentException("no fixture " + fixture);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The reader, budget and cache as Spring makes them, with or without the school's token. */
    GitHubBriefFixture withToken(String token) {
        GitHubApi api = new GitHubApi(gitHub.baseUrl(), token);
        budget = new GitHubBudget(properties, api.hasToken(), calls.scheduler.clock);
        reader = new GitHubReader(properties, api, budget, new GitHubCache(properties, calls.scheduler.clock), calls.scheduler.clock);
        GitHubBriefBuilder builder = new GitHubBriefBuilder(reader, loop, calls.scheduler.clock);
        LastCallEnd lastCall = new LastCallEnd(calls.rooms, calls.attendance, loop);
        GitHubRadar radar = new GitHubRadar(reader, budget, repos, teams, mentors, calls.groups, calls.courses, loop,
                calls.scheduler.clock);
        mvc = MockMvcBuilders.standaloneSetup(new GitHubBriefController(calls.controller(), repos, reader, builder, lastCall),
                new GitHubRadarController(calls.controller(), radar))
                .setControllerAdvice(calls.exceptionHandler(), new GitHubExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
        return this;
    }

    /** The group's call room, its last call over at endedAt (or live since startedAt when endedAt is null). */
    CallRoomEntity room(long groupId, Instant startedAt, Instant endedAt) {
        CallRoomEntity room = new CallRoomEntity();
        room.setContextType(CallContextType.GROUP);
        room.setContextKey(String.valueOf(groupId));
        room.setPurpose("board");
        room.setRoomName("ocs-test-" + groupId);
        room.setState(endedAt == null ? CallState.LIVE : CallState.IDLE);
        room.setCreatedAt(startedAt);
        room.setStartedAt(startedAt);
        room.setEndedAt(endedAt);
        return calls.rooms.save(room);
    }

    ResultActions send(MockHttpServletRequestBuilder request, String uid) throws Exception {
        if (uid != null) {
            request.principal(CallTestStore.login(calls.people.findByUid(uid)));
        }
        return mvc.perform(request.header("Origin", ORIGIN).header("X-Origin", "client"));
    }

    @Override
    public void close() {
        gitHub.close();
        dataSource.destroy();
    }
}
