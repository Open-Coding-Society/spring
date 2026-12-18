package com.open.spring.mvc.github.ship;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.open.spring.mvc.calls.CallConnectionService;
import com.open.spring.mvc.calls.CallExceptionHandler;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.lifecycle.CallJoined;
import com.open.spring.mvc.calls.lifecycle.CallLeft;
import com.open.spring.mvc.calls.lifecycle.CallStarted;
import com.open.spring.mvc.capstone.advice.AdviceStore;
import com.open.spring.mvc.capstone.advice.AdviceTableInitializer;
import com.open.spring.mvc.capstone.andon.CapstoneTestTeams;
import com.open.spring.mvc.github.GitHubExceptionHandler;
import com.open.spring.mvc.github.GitHubPackage;
import com.open.spring.mvc.github.GitHubTeamRepos;
import com.open.spring.mvc.groups.ClassGroupMembershipService;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.person.Person;

/**
 * The capstone school (CapstoneTestTeams: CSA with OCS Comm and Cap and Jarvis3000) on Galène or the mesh, with
 * advice's repo table on real SQLite where OCS Comm and Cap (12) saved ocs-demo/comm-and-cap and Jarvis3000 (13)
 * saved nothing, a stand-in GitHub the test changes between ticks, and the showcase's watcher and sections. Calls
 * are joined and left through the store's own transport, and the lifecycle events it publishes reach the watcher
 * the way Spring delivers them.
 */
final class ShowcaseFixture implements AutoCloseable {

    final CapstoneTestTeams school;
    final CallTestStore store;
    final FakeShowcaseGitHub github = new FakeShowcaseGitHub();
    final GitHubShowcaseProperties settings = new GitHubShowcaseProperties();
    final CapstoneReadyProperties ready = new CapstoneReadyProperties();
    final CapstoneTimelapseProperties timelapse = new CapstoneTimelapseProperties();
    final AdviceStore advice;
    final GitHubTeamRepos repos;
    final GitHubShipWatcher watcher;
    final GitHubTimelapseScreens screens = new GitHubTimelapseScreens();
    final GitHubTimelapseService timelapses;
    private final Map<String, String> connections = new HashMap<>();
    private int delivered;

    /** The school on Galène. */
    ShowcaseFixture() {
        this(new CallTestStore());
    }

    ShowcaseFixture(CallTestStore store) {
        this.store = store;
        school = new CapstoneTestTeams(store);
        try {
            new AdviceTableInitializer(school.jdbc, store.properties).createAdviceTables().run(null);
        } catch (Exception e) {
            throw new IllegalStateException("the advice tables weren't made", e);
        }
        advice = new AdviceStore(school.jdbc);
        advice.setRepo(CapstoneTestTeams.COMM, "ocs-demo/comm-and-cap", "ada", Instant.parse("2026-12-01T17:00:00Z"));
        repos = new GitHubTeamRepos(advice, store.groups,
                new MentorAccess(store.groups, new ClassGroupMembershipService(store.groups, store.people, store.courses)));
        github.now = store.scheduler.clock.instant();
        watcher = new GitHubShipWatcher(github, repos, school.teams, store.directory, store.presence, settings,
                store.scheduler.clock);
        timelapses = new GitHubTimelapseService(github, repos, school.teams, screens, settings, timelapse, store.properties,
                store.scheduler.clock);
    }

    Instant now() {
        return store.scheduler.clock.instant();
    }

    /** Moves the clock on; the stand-in GitHub answers as of the new time. */
    void advance(Duration duration) {
        store.scheduler.advance(duration);
        github.now = now();
    }

    Person person(String uid) {
        return school.person(uid);
    }

    /** Opens the team's call room (OCS Comm and Cap's unless another group is named). */
    CallRoomEntity teamCall(long groupId, String openerUid) {
        return store.service.openFor(person(openerUid), CallContextType.GROUP, String.valueOf(groupId), null);
    }

    CallRoomEntity courseRoom(String course) {
        return store.service.openFor(person("avery"), CallContextType.COURSE, course, null);
    }

    private CallParticipant participant(String uid) {
        Person person = person(uid);
        CallParticipant participant = new CallParticipant(CallTestStore.identityOf(uid), uid, Set.copyOf(person.getRoles()));
        store.presence.rememberPass(participant);
        return participant;
    }

    /** Someone joins the call through the store's transport (Galène's events, or the mesh relay). */
    void join(CallRoomEntity room, String uid) {
        CallParticipant participant = participant(uid);
        String key = room.getRoomName() + "|" + uid;
        if (store.mesh != null) {
            var page = store.mesh.join(room.getRoomName(), participant.identity(),
                    store.mesh.issuePass(room.getRoomName(), participant.identity()));
            connections.put(key, page.connection());
        } else {
            String connection = "c-" + uid + "-" + room.getId();
            store.connections.joined(room.getRoomName(), connection, participant.identity());
            connections.put(key, connection);
        }
        deliver();
    }

    void leave(CallRoomEntity room, String uid) {
        String key = room.getRoomName() + "|" + uid;
        String identity = CallTestStore.identityOf(uid);
        if (store.mesh != null) {
            store.mesh.leave(room.getRoomName(), identity, connections.remove(key));
        } else {
            store.connections.left(room.getRoomName(), connections.remove(key), identity);
        }
        // The mesh hands a departure over on the calls supervisor's next run.
        store.scheduler.runDue();
        deliver();
    }

    /** The last person left: after FINISH_AFTER the call ends. */
    void finish() {
        store.scheduler.runDue();
        advance(CallConnectionService.FINISH_AFTER);
        deliver();
    }

    /** Hands the watcher every lifecycle event the store published since the last time, as Spring would. */
    void deliver() {
        List<Object> published = store.published();
        while (delivered < published.size()) {
            Object event = published.get(delivered++);
            if (event instanceof CallStarted started) {
                watcher.started(started);
            } else if (event instanceof CallJoined joined) {
                watcher.joined(joined);
            } else if (event instanceof CallLeft left) {
                watcher.left(left);
            } else if (event instanceof CallEnded ended) {
                watcher.ended(ended);
            }
        }
    }

    /** The controllers over this school, answering refusals as Spring's two handlers do. */
    MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(
                new GitHubReadyController(store.controller(), repos, github, ready, store.scheduler.clock),
                new GitHubTimelapseController(store.controller(), repos, timelapses, screens))
                .setControllerAdvice(new Refusals(new StaticListableBeanFactory(Map.of("callsProperties", store.properties))
                        .getBeanProvider(CallsProperties.class)), new GitHubExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
    }

    /**
     * CallExceptionHandler as it answers for this package (GitHubPackage is in its basePackageClasses, which covers
     * the packages under it). An inner class, so no component scan ever registers a second CallExceptionHandler.
     */
    @RestControllerAdvice(basePackageClasses = GitHubPackage.class)
    class Refusals extends CallExceptionHandler {
        Refusals(ObjectProvider<CallsProperties> properties) {
            super(properties);
        }
    }

    ResultActions send(MockMvc mvc, MockHttpServletRequestBuilder request, String uid) throws Exception {
        if (uid != null) {
            request.principal(CallTestStore.login(person(uid)));
        }
        return mvc.perform(request.header("Origin", CapstoneTestTeams.ORIGIN).header("X-Origin", "client"));
    }

    @Override
    public void close() {
        watcher.stop();
        timelapses.stop();
        school.close();
    }
}
