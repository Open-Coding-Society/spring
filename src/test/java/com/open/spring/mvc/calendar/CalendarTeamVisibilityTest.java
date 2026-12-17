package com.open.spring.mvc.calendar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.open.spring.mvc.calendar.CalendarVisibilityProperties.TeamEventAudience;
import com.open.spring.mvc.groups.ClassGroupMembershipService;
import com.open.spring.mvc.groups.CourseGroupProperties;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;

/**
 * Who sees a team's calendar events (calendar.team-events-visible-to). SIGNED_IN, the default, is today's
 * calendar: everyone signed in sees every event. MEMBERS shows a team's events (an event whose groupName is a
 * group that isn't a class group) only to that team's members, teachers and admins. Class events, events with
 * no group and personal events keep their own rules. Every GET route of /api/calendar that returns events
 * goes through the one hook in CalendarEventService.
 */
class CalendarTeamVisibilityTest {

    private final GroupsJpaRepository groups = mock(GroupsJpaRepository.class);
    private final PersonJpaRepository people = mock(PersonJpaRepository.class);
    private final CalendarVisibilityProperties properties = new CalendarVisibilityProperties();
    private final Map<String, Person> byUid = new HashMap<>();
    private final Map<Long, Groups> groupRows = new HashMap<>();
    private final Map<Long, List<Long>> members = new HashMap<>();
    private CalendarTeamVisibility visibility;

    private final CalendarEventEntity teamDemo = event("Jarvis3000 demo prep", "Jarvis3000", null);
    private final CalendarEventEntity classQuiz = event("Unit 3 quiz", "CSA", null);
    private final CalendarEventEntity open = event("Assembly", "", null);
    private final CalendarEventEntity label = event("Pathway night", "CS Pathway", null);
    private final CalendarEventEntity personal = event("Dentist", "", "callstudent4");

    private static CalendarEventEntity event(String title, String groupName, String individual) {
        CalendarEventEntity event = new CalendarEventEntity(LocalDate.now().plusDays(1), title, "", "event", "CSA", "",
                groupName, individual);
        ReflectionTestUtils.setField(event, "id", (long) title.hashCode());
        return event;
    }

    private Person person(long id, String uid, String... roles) {
        Person person = new Person();
        ReflectionTestUtils.setField(person, "id", id);
        person.setUid(uid);
        person.setName(uid);
        person.setRoles(new ArrayList<>(Arrays.asList(roles)));
        byUid.put(uid, person);
        return person;
    }

    private void group(long id, String name, Person... in) {
        Groups group = new Groups();
        ReflectionTestUtils.setField(group, "id", id);
        group.setName(name);
        groupRows.put(id, group);
        members.put(id, Arrays.stream(in).map(Person::getId).toList());
    }

    @BeforeEach
    void setUp() {
        Person student3 = person(3, "callstudent3", "ROLE_USER", "ROLE_STUDENT");
        Person student4 = person(4, "callstudent4", "ROLE_USER", "ROLE_STUDENT");
        Person mentor = person(5, "callmentor", "ROLE_USER", "ROLE_MENTOR");
        person(6, "callteacher", "ROLE_USER", "ROLE_TEACHER");
        person(7, "calladmin", "ROLE_USER", "ROLE_ADMIN");
        group(20, "CSA", student3, student4);
        group(21, "Jarvis3000", student4, mentor);
        group(22, "OCS Comm and Cap", student3, mentor);
        when(people.findByUid(anyString())).thenAnswer(call -> byUid.get(call.<String>getArgument(0)));
        when(groups.findByName(anyString())).thenAnswer(call -> groupRows.values().stream()
                .filter(group -> group.getName().equals(call.getArgument(0))).findFirst());
        when(groups.findGroupsByPersonId(anyLong())).thenAnswer(call -> groupRows.values().stream()
                .filter(group -> members.get(group.getId()).contains(call.<Long>getArgument(0))).toList());
        CourseGroupProperties courses = new CourseGroupProperties();
        courses.setClassGroups(List.of("CSA", "CSP", "CSH", "CSSE"));
        visibility = new CalendarTeamVisibility(properties, new ClassGroupMembershipService(groups, people, courses),
                groups, people);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private Set<String> seenBy(String uid) {
        List<CalendarEventEntity> all = List.of(teamDemo, classQuiz, open, label, personal);
        Set<String> titles = new TreeSet<>();
        visibility.visibleTo(all, uid).forEach(event -> titles.add(event.getTitle()));
        return titles;
    }

    private static Set<String> titles(String... titles) {
        return new TreeSet<>(Arrays.asList(titles));
    }

    @Test
    void signedInByDefaultEveryoneSeesTodaysCalendar() {
        assertEquals(TeamEventAudience.SIGNED_IN, new CalendarVisibilityProperties().getTeamEventsVisibleTo());
        Set<String> everything = titles("Jarvis3000 demo prep", "Unit 3 quiz", "Assembly", "Pathway night", "Dentist");
        for (String uid : List.of("callstudent3", "callstudent4", "callteacher", "callmentor")) {
            assertEquals(everything, seenBy(uid), uid);
        }
    }

    // The calendar.* lines application.properties documents bind to CalendarVisibilityProperties (a misspelt key
    // would be ignored without a word otherwise) and say its defaults, so a server without them behaves the same.
    @Test
    void theDocumentedCalendarKeysBindAndSayTheDefaults() throws IOException {
        Properties file = new Properties();
        try (InputStream in = Files.newInputStream(Path.of("src/main/resources/application.properties"))) {
            file.load(in);
        }
        Map<String, String> keys = new HashMap<>();
        file.stringPropertyNames().stream().filter(key -> key.startsWith("calendar."))
                .forEach(key -> keys.put(key, file.getProperty(key).trim()));

        CalendarVisibilityProperties bound = new Binder(new MapConfigurationPropertySource(keys))
                .bind("calendar", Bindable.ofInstance(new CalendarVisibilityProperties()),
                        new NoUnboundElementsBindHandler(BindHandler.DEFAULT))
                .orElseGet(CalendarVisibilityProperties::new);

        assertEquals(new CalendarVisibilityProperties(), bound);
    }

    @Test
    void withMembersATeamsEventsShowOnlyToItsMembersTeachersAndAdmins() {
        properties.setTeamEventsVisibleTo(TeamEventAudience.MEMBERS);

        assertEquals(titles("Unit 3 quiz", "Assembly", "Pathway night", "Dentist"), seenBy("callstudent3"),
                "not on Jarvis3000");
        assertEquals(titles("Jarvis3000 demo prep", "Unit 3 quiz", "Assembly", "Pathway night", "Dentist"),
                seenBy("callstudent4"), "on the team");
        assertEquals(titles("Jarvis3000 demo prep", "Unit 3 quiz", "Assembly", "Pathway night", "Dentist"),
                seenBy("callmentor"), "the team's mentor is in its group");
        assertEquals(titles("Jarvis3000 demo prep", "Unit 3 quiz", "Assembly", "Pathway night", "Dentist"),
                seenBy("callteacher"));
        assertEquals(titles("Jarvis3000 demo prep", "Unit 3 quiz", "Assembly", "Pathway night", "Dentist"),
                seenBy("calladmin"));
        assertEquals(titles("Unit 3 quiz", "Assembly", "Pathway night", "Dentist"), seenBy(null),
                "nobody signed in sees no team's events");
    }

    @Test
    void aTeamIsTheGroupNamedExactlyWithSpacesAroundItIgnored() {
        properties.setTeamEventsVisibleTo(TeamEventAudience.MEMBERS);
        CalendarEventEntity typed = event("Standup", " Jarvis3000 ", null);

        assertEquals(List.of(typed), visibility.visibleTo(List.of(typed), "callstudent4"));
        assertEquals(List.of(), visibility.visibleTo(List.of(typed), "callstudent3"));
    }

    @Test
    void aPersonalEventKeepsItsOwnRuleEvenWhenItNamesATeam() {
        properties.setTeamEventsVisibleTo(TeamEventAudience.MEMBERS);
        CalendarEventEntity mine = event("My booth practice", "Jarvis3000", "callstudent3");
        CalendarEventService service = service(mock(CalendarEventJpaRepository.class));

        assertEquals(List.of(mine), service.visibleTo(List.of(mine), "callstudent3"), "its owner sees it, off the team");
        assertEquals(List.of(), service.visibleTo(List.of(mine), "callstudent4"), "nobody else does, on the team or not");
    }

    private CalendarEventService service(CalendarEventJpaRepository repository) {
        CalendarEventService service = new CalendarEventService();
        ReflectionTestUtils.setField(service, "calendarEventRepository", repository);
        ReflectionTestUtils.setField(service, "teamVisibility", visibility);
        return service;
    }

    // The one hook every events route goes through: GET mappings that return events are checked as a
    // non-member, a member and a teacher; the rest return breaks or a count, which never name a team.
    // /events/filter answers only the viewer's own appointments (its individual is the viewer unless the
    // query names one), so it never carries a team's event at all.
    private static final Map<String, String> EVENT_ROUTES = Map.of(
            "/events/{date}", "/api/calendar/events/" + LocalDate.now().plusDays(1),
            "/events", "/api/calendar/events",
            "/events/filter", "/api/calendar/events/filter",
            "/events/range", "/api/calendar/events/range?start=2026-01-01&end=2027-12-31",
            "/events/next-day", "/api/calendar/events/next-day",
            "/events/bulk", "/api/calendar/events/bulk?startDate=2026-01-01&endDate=2027-12-31");
    private static final Set<String> OWN_APPOINTMENTS_ONLY = Set.of("/events/filter");
    private static final Set<String> NO_EVENTS = Set.of(
            "/appointments/count", "/breaks", "/breaks/by-date", "/breaks/is-break-day", "/breaks/{id}");

    @Test
    void everyGetMappingIsEitherCheckedHereOrReturnsNoEvents() {
        Set<String> mapped = new TreeSet<>();
        for (Method method : CalendarEventApiRestController.class.getDeclaredMethods()) {
            GetMapping mapping = method.getAnnotation(GetMapping.class);
            if (mapping != null) {
                mapped.addAll(Arrays.asList(mapping.value().length > 0 ? mapping.value() : mapping.path()));
            }
        }
        Set<String> known = new TreeSet<>(EVENT_ROUTES.keySet());
        known.addAll(NO_EVENTS);
        assertEquals(known, mapped, "a new GET route must go through CalendarEventService.visibleTo and be listed here");
    }

    @Test
    void everyEventsRouteHidesATeamsEventFromANonMemberUnderMembers() throws Exception {
        properties.setTeamEventsVisibleTo(TeamEventAudience.MEMBERS);
        CalendarEventJpaRepository repository = mock(CalendarEventJpaRepository.class);
        List<CalendarEventEntity> rows = List.of(teamDemo, classQuiz);
        when(repository.findAll()).thenReturn(rows);
        when(repository.findByDate(any())).thenReturn(rows);
        when(repository.findByDateBetween(any(), any())).thenReturn(rows);
        CalendarEventService service = service(repository);
        CalendarEventApiRestController controller = new CalendarEventApiRestController();
        ReflectionTestUtils.setField(controller, "calendarEventService", service);
        ObjectMapper json = Jackson2ObjectMapperBuilder.json().featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .build();

        for (Map.Entry<String, String> route : EVENT_ROUTES.entrySet()) {
            boolean ownOnly = OWN_APPOINTMENTS_ONLY.contains(route.getKey());
            Set<String> everything = ownOnly ? titles() : titles("Jarvis3000 demo prep", "Unit 3 quiz");
            assertEquals(ownOnly ? titles() : titles("Unit 3 quiz"), titlesFrom(mvc, json, route.getValue(), "callstudent3"),
                    route.getKey());
            assertEquals(everything, titlesFrom(mvc, json, route.getValue(), "callstudent4"), route.getKey());
            assertEquals(everything, titlesFrom(mvc, json, route.getValue(), "callteacher"), route.getKey());
        }
    }

    private Set<String> titlesFrom(MockMvc mvc, ObjectMapper json, String url, String uid) throws Exception {
        UserDetails user = User.withUsername(uid).password("unused").roles("USER").build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        String body = mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Set<String> titles = new TreeSet<>();
        for (JsonNode node : json.readTree(body)) {
            titles.add(node.get("title").asText());
        }
        return titles;
    }
}
