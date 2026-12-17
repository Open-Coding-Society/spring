package com.open.spring.mvc.calls.helpline;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.groups.CapstoneGroupMap;
import com.open.spring.mvc.groups.ClassGroupMembershipService;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.helpdesk.HelpDeskService;
import com.open.spring.mvc.helpdesk.HelpRequestEntity;
import com.open.spring.mvc.helpdesk.HelpRequestJpaRepository;
import com.open.spring.mvc.helpdesk.HelperProfileJpaRepository;
import com.open.spring.mvc.person.Person;

/**
 * The help line over a CallTestStore (people, groups, calls on either transport), a real HelpDeskService
 * over in-memory Help Desk rows, and help_request_teams on real SQLite. Two capstone teams, OCS Comm and
 * Cap (12) and Jarvis3000 (13), both mentored by callmentor; callmentor2 mentors no team; CSA (20) is a class.
 */
final class HelpLineFixture implements AutoCloseable {

    final CallTestStore calls;
    final Map<String, HelpRequestEntity> requests = new LinkedHashMap<>();
    final HelpLineProperties properties = new HelpLineProperties();
    final HelpLineStore store;
    final HelpLineVisits visits;
    final HelpLineService service;
    final HelpLineFeedSection feed;
    final HelpLineVisitAccess access;
    final HelpLineVisitWait wait;
    final MockMvc mvc;
    private final SingleConnectionDataSource dataSource;

    HelpLineFixture(CallTestStore calls) {
        this.calls = calls;
        Person s1 = calls.person(1, "callstudent1", "ROLE_USER", "ROLE_STUDENT");
        Person s2 = calls.person(2, "callstudent2", "ROLE_USER", "ROLE_STUDENT");
        Person mentor = calls.person(3, "callmentor", "ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
        calls.person(4, "callteacher", "ROLE_USER", "ROLE_TEACHER");
        calls.person(5, "callmentor2", "ROLE_USER", "ROLE_MENTOR");
        Person s3 = calls.person(7, "callstudent3", "ROLE_USER", "ROLE_STUDENT");
        Person s4 = calls.person(8, "callstudent4", "ROLE_USER", "ROLE_STUDENT");
        calls.group(12, "OCS Comm and Cap", s1, s2, mentor);
        calls.group(13, "Jarvis3000", s3, s4, mentor);
        calls.group(20, "CSA", s1, s2, s3, s4);

        HelpRequestJpaRepository repository = mock(HelpRequestJpaRepository.class);
        when(repository.findById(anyString())).thenAnswer(call -> Optional.ofNullable(requests.get(call.<String>getArgument(0))));
        when(repository.findTop200ByStatusOrderByCreatedAtDesc(anyString())).thenAnswer(call -> requests.values().stream()
                .filter(row -> row.getStatus().equals(call.getArgument(0)))
                .sorted(Comparator.comparing(HelpRequestEntity::getCreatedAt).reversed()).toList());
        when(repository.findTop200ByOrderByCreatedAtDesc()).thenAnswer(call -> requests.values().stream()
                .sorted(Comparator.comparing(HelpRequestEntity::getCreatedAt).reversed()).toList());
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        HelpDeskService helpDesk = new HelpDeskService(repository, mock(HelperProfileJpaRepository.class),
                new SimpMessagingTemplate((message, timeout) -> true));

        dataSource = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        new HelpLineTableInitializer(jdbc, calls.properties).initialize();
        store = new HelpLineStore(jdbc);
        visits = new HelpLineVisits(calls.scheduler.clock);
        MentorAccess mentors = new MentorAccess(calls.groups,
                new ClassGroupMembershipService(calls.groups, calls.people, calls.courses));
        CapstoneGroupMap teams = new CapstoneGroupMap(
                "{\"/capstone/communication-system/\":\"OCS Comm and Cap\",\"/capstone/jarvis/\":\"Jarvis3000\"}");
        service = new HelpLineService(helpDesk, store, visits, properties, calls.groups, mentors, teams,
                calls.groupChats, calls.rooms, calls.rules, calls.scheduler.clock);
        feed = new HelpLineFeedSection(service);
        access = new HelpLineVisitAccess(visits);
        wait = new HelpLineVisitWait(visits, calls.policy);
        calls.with(access).with(wait).with(feed);
        mvc = MockMvcBuilders.standaloneSetup(new HelpLineApiRestController(calls.controller(), service))
                .setControllerAdvice(calls.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
    }

    /** The help line in a context without Help Desk or the capstone group map (the calls boot slice). */
    HelpLineService withoutHelpDesk() {
        return new HelpLineService(null, store, visits, properties, calls.groups, null, null, calls.groupChats,
                calls.rooms, calls.rules, calls.scheduler.clock);
    }

    /** An open Help Desk request of this student in this course, asked this many minutes ago. */
    String ask(String uid, String course, int minutesAgo, String urgency) {
        HelpRequestEntity request = new HelpRequestEntity();
        request.setId(UUID.randomUUID().toString());
        request.setRequesterUid(uid);
        request.setRequesterName(uid + " full name");
        request.setLessonUrl("/csa/lessons/arrays/");
        request.setLessonTitle("Arrays");
        request.setCourse(course);
        request.setPart("Code");
        request.setDescription("secret description of " + uid);
        request.setUrgency(urgency);
        request.setStatus("OPEN");
        long at = calls.scheduler.clock.instant().minus(Duration.ofMinutes(minutesAgo)).toEpochMilli();
        request.setCreatedAt(at);
        request.setUpdatedAt(at);
        requests.put(request.getId(), request);
        return request.getId();
    }

    /** Links a request to a team as its student would. */
    long link(String requestId, long groupId) {
        Person student = calls.people.findByUid(requests.get(requestId).getRequesterUid());
        return ((Number) service.linkTeam(student, requestId, groupId).get("ticket")).longValue();
    }

    Instant now() {
        return calls.scheduler.clock.instant();
    }

    @Override
    public void close() {
        dataSource.destroy();
    }

    static List<CallTestStore> transports() {
        return List.of(new CallTestStore(), CallTestStore.mesh());
    }
}
