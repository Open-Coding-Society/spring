package com.open.spring.mvc.calls.hours;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.open.spring.mvc.calls.CallTestStore;

/**
 * /api/mentor-hours as each role: a mentor reads only their own hours and log, a teacher or admin reads
 * the queue and decides each pending hour once, and every refusal is {"reason": ...}.
 */
class MentorHoursHttpTest {

    private static final String ORIGIN = "http://localhost:4500";

    private SingleConnectionDataSource dataSource;
    private CallTestStore calls;
    private MentorHoursStore store;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        dataSource = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        calls = new CallTestStore();
        new MentorHoursTableInitializer(jdbc, calls.properties).initialize();
        store = new MentorHoursStore(jdbc);
        calls.person(1, "callstudent1", "ROLE_USER", "ROLE_STUDENT");
        calls.person(3, "callmentor", "ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
        calls.person(5, "callmentor2", "ROLE_USER", "ROLE_MENTOR");
        calls.person(4, "callteacher", "ROLE_USER", "ROLE_TEACHER");
        calls.person(6, "calladmin", "ROLE_USER", "ROLE_ADMIN");
        MentorHoursService service = new MentorHoursService(store, calls.people, calls.properties, calls.scheduler.clock);
        mvc = MockMvcBuilders.standaloneSetup(new MentorHoursApiRestController(calls.controller(), service))
                .setControllerAdvice(calls.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
        // Two of Morgan's calls this month and one of Drew's.
        store.insertPending(MentorHoursStoreTest.hour("callmentor", 7L, Instant.parse("2026-11-20T20:00:00Z").toEpochMilli(), 12));
        store.insertPending(MentorHoursStoreTest.hour("callmentor", 8L, Instant.parse("2026-11-21T20:00:00Z").toEpochMilli(), 30));
        store.insertPending(MentorHoursStoreTest.hour("callmentor2", 9L, Instant.parse("2026-11-21T21:00:00Z").toEpochMilli(), 20));
    }

    @AfterEach
    void tearDown() {
        dataSource.destroy();
    }

    private long idOf(long roomId) {
        return store.find(null, null).stream().filter(row -> row.callRoomId() == roomId).findFirst().orElseThrow().id();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String uid) throws Exception {
        return mvc.perform(request.principal(CallTestStore.login(calls.people.findByUid(uid)))
                .header("Origin", ORIGIN).header("X-Origin", "client"));
    }

    private ResultActions decide(String uid, long id, String action, String body) throws Exception {
        return send(post("/api/mentor-hours/" + id + "/" + action).contentType(MediaType.APPLICATION_JSON).content(body), uid);
    }

    @Test
    void aMentorSeesOnlyTheirOwnHoursWithTotals() throws Exception {
        send(get("/api/mentor-hours/mine"), "callmentor").andExpect(status().isOk())
                .andExpect(jsonPath("$.hours.length()").value(2))
                .andExpect(jsonPath("$.hours[0].room.id").value(8))
                .andExpect(jsonPath("$.hours[0].room.type").value("GROUP"))
                .andExpect(jsonPath("$.hours[0].room.key").value("12"))
                .andExpect(jsonPath("$.hours[0].status").value("pending"))
                .andExpect(jsonPath("$.hours[0].supervisedMinutes").value(30))
                .andExpect(jsonPath("$.totals.pendingMinutes").value(42))
                .andExpect(jsonPath("$.totals.approvedMinutes").value(0));
    }

    @Test
    void onlyMentorsHaveAMineList() throws Exception {
        send(get("/api/mentor-hours/mine"), "callstudent1").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_MENTOR"));
        send(get("/api/mentor-hours/mine"), "callteacher").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_MENTOR"));
    }

    @Test
    void theQueueIsForTeachersAndAdmins() throws Exception {
        send(get("/api/mentor-hours").param("status", "pending"), "callteacher").andExpect(status().isOk())
                .andExpect(jsonPath("$.hours.length()").value(3))
                .andExpect(jsonPath("$.hours[0].mentor.uid").value("callmentor2"));
        send(get("/api/mentor-hours"), "calladmin").andExpect(status().isOk());
        send(get("/api/mentor-hours"), "callmentor").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_STAFF"));
        send(get("/api/mentor-hours"), "callstudent1").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_STAFF"));
        send(get("/api/mentor-hours").param("status", "sideways"), "callteacher").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("BAD_STATUS"));
    }

    @Test
    void aTeacherApprovesAnHourOnceWithTheMinutesTheyChoose() throws Exception {
        long id = idOf(8L);
        decide("callteacher", id, "approve", "{\"minutes\":25,\"note\":\"Ran the board well\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("approved"))
                .andExpect(jsonPath("$.approvedMinutes").value(25))
                .andExpect(jsonPath("$.decidedBy.name").value("callteacher"));
        decide("callteacher", id, "approve", "{\"minutes\":25}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("NOT_PENDING"));
        send(get("/api/mentor-hours/mine"), "callmentor").andExpect(jsonPath("$.totals.approvedMinutes").value(25))
                .andExpect(jsonPath("$.totals.pendingMinutes").value(12));
    }

    @Test
    void approvedMinutesStayWithinTheMinutesMeasured() throws Exception {
        long id = idOf(7L);
        decide("callteacher", id, "approve", "{\"minutes\":13}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("BAD_MINUTES"));
        decide("callteacher", id, "approve", "{\"minutes\":0}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("BAD_MINUTES"));
        decide("callteacher", id, "approve", "{}").andExpect(status().isOk()).andExpect(jsonPath("$.approvedMinutes").value(12));
    }

    @Test
    void aRejectionNeedsANote() throws Exception {
        long id = idOf(9L);
        decide("calladmin", id, "reject", "{\"note\":\"  \"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("NOTE_REQUIRED"));
        decide("calladmin", id, "reject", "{\"note\":\"Not a mentor hour\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("rejected"))
                .andExpect(jsonPath("$.note").value("Not a mentor hour"));
    }

    @Test
    void mentorsAndStudentsCannotDecide() throws Exception {
        long id = idOf(7L);
        decide("callmentor", id, "approve", "{}").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_STAFF"));
        decide("callstudent1", id, "reject", "{\"note\":\"no\"}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_STAFF"));
        decide("callteacher", 999L, "approve", "{}").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("HOURS_NOT_FOUND"));
    }

    @Test
    void theLogHoldsApprovedHoursAndIsTheMentorsOwnOrStaffs() throws Exception {
        decide("callteacher", idOf(8L), "approve", "{\"minutes\":30}");

        send(get("/api/mentor-hours/log").param("uid", "callmentor"), "callmentor").andExpect(status().isOk())
                .andExpect(jsonPath("$.mentor.uid").value("callmentor"))
                .andExpect(jsonPath("$.hours.length()").value(1))
                .andExpect(jsonPath("$.totals.approvedMinutes").value(30));
        send(get("/api/mentor-hours/log").param("uid", "callmentor"), "callteacher").andExpect(status().isOk());
        send(get("/api/mentor-hours/log").param("uid", "callmentor"), "callmentor2").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_YOURS"));
        send(get("/api/mentor-hours/log").param("uid", "callmentor"), "callstudent1").andExpect(status().isForbidden());
        send(get("/api/mentor-hours/log").param("uid", "nobody"), "callteacher").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("PERSON_NOT_FOUND"));
    }

    @Test
    void aRequestFromAnotherPageIsRefused() throws Exception {
        mvc.perform(get("/api/mentor-hours/mine").principal(CallTestStore.login(calls.people.findByUid("callmentor")))
                .header("Origin", "https://student.example.test").header("X-Origin", "client"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("origin_rejected"));
    }
}
