package com.open.spring.mvc.calls.events;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.person.Person;

/**
 * An event's times on its room (PUT, GET and DELETE /api/calls/{id}/windows) over both transports: moderators
 * save and delete, anyone allowed in the room reads, every refusal says why; and the join rule, which with
 * calls.events.enforce-windows on lets students and mentors in on an event's day only from
 * calls.events.window-lead-minutes before its start to its end, never refuses a teacher, and leaves every
 * other day (and every room without windows) as it was.
 */
class CallEventWindowsHttpTest {

    private static final String ORIGIN = "http://localhost:4500";
    // The store's clock starts at 2026-11-22T12:00:00Z, 4:00 AM in Los Angeles. Demo Day is 10 AM to noon there.
    private static final String DEMO = "{\"sourceKey\":\"/events/capstone-demo-day/\",\"title\":\"Capstone Demo Day\","
            + "\"startsAt\":\"2026-11-22T18:00:00Z\",\"endsAt\":\"2026-11-22T20:00:00Z\",\"timezone\":\"America/Los_Angeles\"}";

    private CallTestStore store;
    private MockMvc mvc;
    private CallRoomEntity room;
    private CallEventsProperties properties;
    private final List<CallEventWindowEntity> rows = new ArrayList<>();

    private void call(CallTestStore withStore, boolean enforce) {
        store = withStore;
        Person ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person niko = store.person(2, "niko", "ROLE_USER", "ROLE_STUDENT");
        Person morgan = store.person(3, "callmentor", "ROLE_USER", "ROLE_MENTOR");
        store.person(4, "avery", "ROLE_USER", "ROLE_TEACHER");
        store.person(5, "stranger", "ROLE_USER", "ROLE_STUDENT");
        store.group(12, "OCS Comm and Cap", ada, niko, morgan);
        store.group(14, "Jarvis3000", niko);
        properties = new CallEventsProperties();
        properties.setEnforceWindows(enforce);
        CallEventWindowJpaRepository windows = repository();
        CallEventWindowService service = new CallEventWindowService(store.service, windows, store.policy, properties,
                store.scheduler.clock);
        store.with(new CallEventWindowRule(service));
        room = store.service.openFor(ada, CallContextType.GROUP, "12", null);
        CallApiRestController calls = store.controller();
        mvc = MockMvcBuilders.standaloneSetup(calls, new CallEventWindowApiRestController(calls, service))
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
    }

    // The windows table, in memory, the way CallTestStore keeps its rooms.
    private CallEventWindowJpaRepository repository() {
        CallEventWindowJpaRepository windows = mock(CallEventWindowJpaRepository.class);
        when(windows.findByCallRoomIdOrderByStartsAtAsc(anyLong())).thenAnswer(call -> rows.stream()
                .filter(row -> row.getCallRoomId().equals(call.getArgument(0)))
                .sorted(Comparator.comparing(CallEventWindowEntity::getStartsAt))
                .toList());
        when(windows.findByCallRoomIdAndSourceKey(anyLong(), anyString())).thenAnswer(call -> rows.stream()
                .filter(row -> row.getCallRoomId().equals(call.getArgument(0)) && row.getSourceKey().equals(call.getArgument(1)))
                .findFirst());
        when(windows.findByIdAndCallRoomId(anyLong(), anyLong())).thenAnswer(call -> rows.stream()
                .filter(row -> row.getId().equals(call.getArgument(0)) && row.getCallRoomId().equals(call.getArgument(1)))
                .findFirst());
        when(windows.save(any(CallEventWindowEntity.class))).thenAnswer(call -> {
            CallEventWindowEntity row = call.getArgument(0);
            if (row.getId() == null) {
                ReflectionTestUtils.setField(row, "id", (long) rows.size() + 1);
                rows.add(row);
            }
            return row;
        });
        doAnswer(call -> rows.remove(call.<CallEventWindowEntity>getArgument(0))).when(windows).delete(any());
        doAnswer(call -> rows.removeIf(row -> Objects.equals(row.getCallRoomId(), call.getArgument(0))
                && row.getEndsAt().isBefore(call.getArgument(1)))).when(windows).deleteByCallRoomIdAndEndsAtBefore(anyLong(), any());
        return windows;
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String uid) throws Exception {
        return mvc.perform(request.principal(CallTestStore.login(store.people.findByUid(uid)))
                .header("Origin", ORIGIN).header("X-Origin", "client"));
    }

    private ResultActions save(String uid, String body) throws Exception {
        MockHttpServletRequestBuilder request = put("/api/calls/" + room.getId() + "/windows").contentType(MediaType.APPLICATION_JSON);
        return send(body == null ? request : request.content(body), uid);
    }

    // Every write says it is JSON, as the pages' fetchOptions do, with or without a body.
    private ResultActions remove(String uid, long windowId) throws Exception {
        return send(delete("/api/calls/" + room.getId() + "/windows/" + windowId).contentType(MediaType.APPLICATION_JSON), uid);
    }

    private ResultActions read(String uid) throws Exception {
        return send(get("/api/calls/" + room.getId() + "/windows"), uid);
    }

    private ResultActions pass(String uid) throws Exception {
        return send(post("/api/calls/" + room.getId() + "/token").contentType(MediaType.APPLICATION_JSON), uid);
    }

    private void savesAndReadsOn(CallTestStore withStore) throws Exception {
        call(withStore, false);

        save("avery", DEMO).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.sourceKey").value("/events/capstone-demo-day/"))
                .andExpect(jsonPath("$.title").value("Capstone Demo Day"))
                .andExpect(jsonPath("$.startsAt").value("2026-11-22T18:00:00Z"))
                .andExpect(jsonPath("$.opensAt").value("2026-11-22T17:50:00Z"))
                .andExpect(jsonPath("$.endsAt").value("2026-11-22T20:00:00Z"))
                .andExpect(jsonPath("$.timezone").value("America/Los_Angeles"));
        read("ada").andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title").value("Capstone Demo Day"));
        read("callmentor").andExpect(status().isOk()).andExpect(jsonPath("$[0].opensAt").value("2026-11-22T17:50:00Z"));

        // Saving the same event again moves its times instead of adding a second window.
        save("avery", DEMO.replace("18:00:00Z", "19:00:00Z").replace("Capstone Demo Day", "Demo Day"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(1));
        read("ada").andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].title").value("Demo Day"));

        remove("avery", 1).andExpect(status().isNoContent());
        read("ada").andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void aTeacherSavesAnEventsTimesAndAnyoneInTheRoomReadsThemOnGalene() throws Exception {
        savesAndReadsOn(new CallTestStore());
    }

    @Test
    void aTeacherSavesAnEventsTimesAndAnyoneInTheRoomReadsThemOnTheMesh() throws Exception {
        savesAndReadsOn(CallTestStore.mesh());
    }

    @Test
    void everyRefusalSaysWhy() throws Exception {
        call(new CallTestStore(), false);

        save("ada", DEMO).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        read("stranger").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MEMBER"));
        save("avery", DEMO).andExpect(status().isOk());
        remove("ada", 1).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        remove("avery", 9).andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("WINDOW_NOT_FOUND"));
        send(get("/api/calls/999/windows"), "ada").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("CALL_NOT_FOUND"));
        mvc.perform(get("/api/calls/" + room.getId() + "/windows").header("Origin", ORIGIN).header("X-Origin", "client"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/calls/" + room.getId() + "/windows")
                .principal(CallTestStore.login(store.people.findByUid("ada"))).header("Origin", "https://elsewhere.example"))
                .andExpect(status().isForbidden());
    }

    @Test
    void aWindowThatIsntAnEventPagesTimesIsRefused() throws Exception {
        call(new CallTestStore(), false);

        for (String bad : List.of(
                DEMO.replace("/events/capstone-demo-day/", "https://elsewhere.example/events/x/"),
                DEMO.replace("/events/capstone-demo-day/", "/events/../calls/"),
                DEMO.replace("Capstone Demo Day", "  "),
                DEMO.replace("Capstone Demo Day", "x".repeat(201)),
                DEMO.replace("2026-11-22T20:00:00Z", "2026-11-22T17:00:00Z"),
                DEMO.replace("2026-11-22T20:00:00Z", "2026-11-24T20:00:00Z"),
                DEMO.replace("2026-11-22T18:00:00Z", "2026-11-21T08:00:00Z").replace("2026-11-22T20:00:00Z", "2026-11-21T09:00:00Z"),
                DEMO.replace("2026-11-22T18:00:00Z", "tomorrow"),
                DEMO.replace("America/Los_Angeles", "Mars/Olympus_Mons"),
                "{}")) {
            save("avery", bad).andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("BAD_WINDOW"));
        }
        save("avery", null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("BAD_WINDOW"));
        read("ada").andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void withWindowsNotEnforcedAWindowChangesNoPass() throws Exception {
        call(new CallTestStore(), false);
        save("avery", DEMO).andExpect(status().isOk());

        pass("ada").andExpect(status().isOk());
    }

    private void enforcedOn(CallTestStore withStore) throws Exception {
        call(withStore, true);
        pass("ada").andExpect(status().isOk()); // no window yet: the room is the team's as always
        save("avery", DEMO).andExpect(status().isOk());

        pass("ada").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("OUTSIDE_WINDOW"));
        pass("callmentor").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("OUTSIDE_WINDOW"));
        pass("avery").andExpect(status().isOk());

        store.scheduler.advance(Duration.parse("PT5H50M")); // 17:50Z, ten minutes before the start
        pass("ada").andExpect(status().isOk());

        store.scheduler.advance(Duration.parse("PT2H10M")); // 20:00Z, the end, still the event's day
        pass("niko").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("OUTSIDE_WINDOW"));

        store.scheduler.advance(Duration.parse("PT13H")); // 09:00Z on the 23rd, 1 AM the next day in Los Angeles
        pass("niko").andExpect(status().isOk());
    }

    @Test
    void enforcedStudentsAndMentorsWaitForTheWindowOnItsDayAndTeachersNeverDoOnGalene() throws Exception {
        enforcedOn(new CallTestStore());
    }

    @Test
    void enforcedStudentsAndMentorsWaitForTheWindowOnItsDayAndTeachersNeverDoOnTheMesh() throws Exception {
        enforcedOn(CallTestStore.mesh());
    }

    @Test
    void anotherRoomsWindowLeavesThisRoomAlone() throws Exception {
        call(new CallTestStore(), true);
        CallRoomEntity jarvis = store.service.openFor(store.people.findByUid("niko"), CallContextType.GROUP, "14", null);
        CallRoomEntity comm = room;
        room = jarvis;
        save("avery", DEMO).andExpect(status().isOk());
        room = comm;

        pass("ada").andExpect(status().isOk());
        Optional<CallEventWindowEntity> saved = rows.stream().findFirst();
        org.junit.jupiter.api.Assertions.assertEquals(jarvis.getId(), saved.orElseThrow().getCallRoomId());
    }
}
