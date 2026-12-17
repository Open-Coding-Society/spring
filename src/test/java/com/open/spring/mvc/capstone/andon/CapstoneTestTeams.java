package com.open.spring.mvc.capstone.andon;

import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.open.spring.mvc.calls.CallExceptionHandler;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.capstone.handoff.TeamHandoffPackage;
import com.open.spring.mvc.groups.CapstoneGroupMap;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.person.Person;

/**
 * The school the capstone extras' tests share: a CSA class with two capstone teams, their mentor, a teacher, a
 * student on no team, and a group that isn't a team; the people and groups live in a CallTestStore, and the two
 * tables in a real in-memory SQLite database. Close it after each test.
 */
public final class CapstoneTestTeams implements AutoCloseable {

    public static final String ORIGIN = "http://localhost:4500";
    public static final long COMM = 12;
    public static final long JARVIS = 13;
    public static final long CLASS = 20;
    public static final long NOT_A_TEAM = 30;
    public static final String MAP = "{\"/capstone/communication-system/\":\"OCS Comm and Cap\",\"/capstone/jarvis/\":\"Jarvis3000\"}";

    public final CallTestStore store;
    public final SingleConnectionDataSource dataSource = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
    public final JdbcTemplate jdbc = new JdbcTemplate(dataSource);
    public final CapstoneTeams teams;

    /** The school on Galène. */
    public CapstoneTestTeams() {
        this(new CallTestStore());
    }

    /** The school on the given store: new CallTestStore() for Galène, CallTestStore.mesh() for the mesh. */
    public CapstoneTestTeams(CallTestStore store) {
        this.store = store;
        Person ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person niko = store.person(2, "niko", "ROLE_USER", "ROLE_STUDENT");
        Person morgan = store.person(3, "callmentor", "ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
        Person avery = store.person(4, "avery", "ROLE_USER", "ROLE_TEACHER");
        Person rory = store.person(5, "rory", "ROLE_USER", "ROLE_STUDENT");
        store.person(6, "stranger", "ROLE_USER", "ROLE_STUDENT");
        store.person(7, "quinn", "ROLE_USER", "ROLE_ADMIN");
        store.group(COMM, "OCS Comm and Cap", ada, niko, morgan);
        store.group(JARVIS, "Jarvis3000", rory, morgan);
        store.group(CLASS, "CSA", ada, niko, rory, avery);
        store.group(NOT_A_TEAM, "Mentor Too Small (test)", ada, morgan);
        teams = new CapstoneTeams(store.groups, new CapstoneGroupMap(MAP), store.courses);
    }

    public Person person(String uid) {
        return store.people.findByUid(uid);
    }

    public Groups group(long id) {
        return store.groups.findById(id).orElseThrow();
    }

    /** The controllers over this school, answering refusals as CallExceptionHandler will for these packages. */
    public MockMvc mvc(Object... controllers) {
        return MockMvcBuilders.standaloneSetup(controllers)
                .setControllerAdvice(new Advice(new StaticListableBeanFactory(Map.of("callsProperties", store.properties))
                        .getBeanProvider(CallsProperties.class)))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
    }

    /** A request as an OCS page sends it, signed in as this person. */
    public static ResultActions send(MockMvc mvc, CapstoneTestTeams school, MockHttpServletRequestBuilder request, String uid)
            throws Exception {
        return mvc.perform(request.principal(CallTestStore.login(school.person(uid)))
                .header("Origin", ORIGIN).header("X-Origin", "client"));
    }

    @Override
    public void close() {
        dataSource.destroy();
    }

    /**
     * CallExceptionHandler's own answers, for the andon and handoff controllers: the integrator adds their package
     * markers to its basePackageClasses (AndonExceptionHandlerScopeTest checks that), and until then these tests
     * reach the same methods through this subclass. It is an inner class, not a static one, so component scanning
     * (an MVC slice's or the application's) never picks it up as a second CallExceptionHandler.
     */
    @RestControllerAdvice(basePackageClasses = { AndonPackage.class, TeamHandoffPackage.class })
    public class Advice extends CallExceptionHandler {
        public Advice(ObjectProvider<CallsProperties> properties) {
            super(properties);
        }
    }
}
