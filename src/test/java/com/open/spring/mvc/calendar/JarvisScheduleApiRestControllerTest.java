package com.open.spring.mvc.calendar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.open.spring.system.SchoolClock;

/** GET /api/jarvis/schedule: the key it asks for, and what it gives out. Runs the real CalendarEventService. */
public class JarvisScheduleApiRestControllerTest {

    private static final String KEY = "test-jarvis-key";
    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 14);

    private final CalendarEventJpaRepository repository = mock(CalendarEventJpaRepository.class);

    // 7 pm on December 14 at the school, already December 15 in UTC
    private final SchoolClock schoolClock = new SchoolClock(
            Clock.fixed(Instant.parse("2026-12-15T03:00:00Z"), ZoneId.of("America/Los_Angeles")));

    private final ObjectMapper json = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private MockMvc serverWithKey(String serverKey) {
        CalendarEventService service = new CalendarEventService();
        ReflectionTestUtils.setField(service, "calendarEventRepository", repository);
        return MockMvcBuilders.standaloneSetup(new JarvisScheduleApiRestController(
                        service, schoolClock, List.of("CSA", "CSP", "CSH", "CSSE"), serverKey))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .build();
    }

    private static CalendarEventEntity event(String title, String course, String classPeriod, String group, String person) {
        return new CalendarEventEntity(MONDAY, title, "a description with a link", "event", course, classPeriod, group, person);
    }

    @Test
    public void theKeyGetsTheDaysClassEvents() throws Exception {
        when(repository.findByDate(MONDAY)).thenReturn(List.of(
                event("[P2] Chat CRUD Operations - Ada, Alan, Grace", "CSA", "P2", "CSA", "")));

        serverWithKey(KEY).perform(get("/api/jarvis/schedule").param("date", "2026-12-14").header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value("2026-12-14"))
                .andExpect(jsonPath("$.breakName").value(""))
                .andExpect(jsonPath("$.events.length()").value(1))
                .andExpect(jsonPath("$.events[0].title").value("[P2] Chat CRUD Operations - Ada, Alan, Grace"))
                .andExpect(jsonPath("$.events[0].course").value("CSA"))
                .andExpect(jsonPath("$.events[0].classPeriod").value("P2"))
                .andExpect(jsonPath("$.events[0].groupName").value("CSA"));
    }

    @Test
    public void withoutTheRightKeyTheCalendarIsNotEvenRead() throws Exception {
        MockMvc server = serverWithKey(KEY);

        server.perform(get("/api/jarvis/schedule")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid or missing API key"));
        server.perform(get("/api/jarvis/schedule").header("X-API-Key", "test-jarvis-kez")).andExpect(status().isUnauthorized());
        server.perform(get("/api/jarvis/schedule").param("key", KEY)).andExpect(status().isUnauthorized());

        verifyNoInteractions(repository);
    }

    @Test
    public void aServerWithNoKeySetRefusesEveryone() throws Exception {
        MockMvc server = serverWithKey("  ");

        server.perform(get("/api/jarvis/schedule").header("X-API-Key", "")).andExpect(status().isUnauthorized());
        server.perform(get("/api/jarvis/schedule").header("X-API-Key", "  ")).andExpect(status().isUnauthorized());

        verifyNoInteractions(repository);
    }

    /** The classroom hears the answer, so one student's own items never leave. */
    @Test
    public void aStudentsOwnEventsAndAppointmentsAreLeftOut() throws Exception {
        CalendarEventEntity ownerless = event("Grade check", "CSA", "P2", "", null);
        ownerless.setType("Appointment");
        when(repository.findByDate(MONDAY)).thenReturn(List.of(
                event("Dentist", "Personal", "", "", "toby"), ownerless, event("Lesson", "CSA", "P2", "", null)));

        serverWithKey(KEY).perform(get("/api/jarvis/schedule").param("date", "2026-12-14").header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events.length()").value(1))
                .andExpect(jsonPath("$.events[0].title").value("Lesson"));
    }

    /** Descriptions hold links and notes, so the answer names exactly what it sends. */
    @Test
    public void anEventCarriesOnlyTheseFields() throws Exception {
        when(repository.findByDate(MONDAY)).thenReturn(List.of(event("Lesson", "CSA", null, null, null)));

        String body = serverWithKey(KEY).perform(get("/api/jarvis/schedule").param("date", "2026-12-14").header("X-API-Key", KEY))
                .andReturn().getResponse().getContentAsString();
        JsonNode sent = json.readTree(body).path("events").path(0);
        Set<String> names = new TreeSet<>();
        sent.fieldNames().forEachRemaining(names::add);

        assertEquals(Set.of("title", "course", "classPeriod", "groupName"), names);
        assertEquals("", sent.path("classPeriod").asText("missing"));
        assertEquals("", sent.path("groupName").asText("missing"));
    }

    /** The calendar page saves "Personal", and a Slack import saves "0", where there is no course. Said out loud they make no sense. */
    @Test
    public void onlyARealCourseIsSentAsTheCourse() throws Exception {
        when(repository.findByDate(MONDAY)).thenReturn(List.of(
                event("Teacher Out", "Personal", "", "", ""), event("Sprint review", "0", "", "", ""), event("Lesson", "csa", "", "", "")));

        serverWithKey(KEY).perform(get("/api/jarvis/schedule").param("date", "2026-12-14").header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[0].course").value(""))
                .andExpect(jsonPath("$.events[1].course").value(""))
                .andExpect(jsonPath("$.events[2].course").value("CSA"));
    }

    @Test
    public void withoutADateItIsTodayAtTheSchool() throws Exception {
        when(repository.findByDate(MONDAY)).thenReturn(List.of(event("Lesson", "CSA", "P2", "", null)));

        serverWithKey(KEY).perform(get("/api/jarvis/schedule").header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value("2026-12-14"))
                .andExpect(jsonPath("$.events[0].title").value("Lesson"));
    }

    @Test
    public void aBreakDayGivesTheBreaksName() throws Exception {
        when(repository.findByDate(MONDAY)).thenReturn(List.of(new CalendarEventEntity(MONDAY, "Winter Break", "", true)));

        serverWithKey(KEY).perform(get("/api/jarvis/schedule").param("date", "2026-12-14").header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.breakName").value("Winter Break"))
                .andExpect(jsonPath("$.events.length()").value(0));
    }

    @Test
    public void aDateItCannotReadIsA400() throws Exception {
        serverWithKey(KEY).perform(get("/api/jarvis/schedule").param("date", "monday").header("X-API-Key", KEY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid date format. Use YYYY-MM-DD."));
    }
}
