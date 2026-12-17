package com.open.spring.mvc.calls.agenda;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.groups.CapstoneGroupMap;
import com.open.spring.mvc.person.Person;

/**
 * POST /api/calls/{id}/agenda/{start|next|stop} and GET /api/calls/{id}/agenda over both transports: who may
 * steer and read, the board-only rule, and every refusal as {"reason": ...}.
 */
class CallAgendaHttpTest {

    private static final String ORIGIN = "http://localhost:4500";
    private static final String FOUR = "{\"sections\":[{\"key\":\"wins\",\"minutes\":5},{\"key\":\"blockers\",\"minutes\":10},"
            + "{\"key\":\"asks\",\"minutes\":10},{\"key\":\"next-steps\",\"minutes\":5}]}";

    private CallTestStore store;
    private MockMvc mvc;
    private CallRoomEntity room;

    private void call(CallTestStore withStore, String purpose) {
        store = withStore;
        store.properties.setPurposes(List.of("meeting", "standup", "board"));
        Person ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person niko = store.person(2, "niko", "ROLE_USER", "ROLE_STUDENT");
        Person morgan = store.person(3, "callmentor", "ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR");
        store.person(4, "avery", "ROLE_USER", "ROLE_TEACHER");
        store.person(5, "stranger", "ROLE_USER", "ROLE_STUDENT");
        store.group(12, "OCS Comm and Cap", ada, niko, morgan);
        store.group(13, "Mentor Too Small (test)", ada, morgan);
        CallAgendaService agendas = new CallAgendaService(store.service, store.presence, store.tokens, store.directory,
                store.groups, store.policy, new CallAgendaProperties(), store.scheduler.clock);
        store.with(new CallAgendaSection(agendas))
                .with(new BoardCallRule(store.groups, store.policy,
                        new CapstoneGroupMap("{\"/capstone/ocs-comm/\":\"OCS Comm and Cap\"}")));
        room = store.service.openFor(ada, CallContextType.GROUP, "12", purpose);
        CallApiRestController calls = store.controller();
        mvc = MockMvcBuilders.standaloneSetup(calls, new CallAgendaApiRestController(calls, agendas))
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
    }

    private void inCall(String uid) {
        CallParticipant participant = store.tokens.participant(store.people.findByUid(uid));
        store.presence.rememberPass(participant);
        if (store.mesh != null) {
            store.mesh.join(room.getRoomName(), participant.identity(),
                    store.mesh.issuePass(room.getRoomName(), participant.identity()));
        } else {
            store.connections.joined(room.getRoomName(), "c-" + uid, participant.identity());
        }
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String uid) throws Exception {
        return mvc.perform(request.principal(CallTestStore.login(store.people.findByUid(uid)))
                .header("Origin", ORIGIN).header("X-Origin", "client"));
    }

    private ResultActions steer(String uid, String action, String body) throws Exception {
        // Every write says it is JSON, as the pages' fetchOptions do, with or without a body.
        MockHttpServletRequestBuilder request = post("/api/calls/" + room.getId() + "/agenda/" + action)
                .contentType(MediaType.APPLICATION_JSON);
        if (body != null) {
            request = request.content(body);
        }
        return send(request, uid);
    }

    private ResultActions read(String uid) throws Exception {
        return send(get("/api/calls/" + room.getId() + "/agenda"), uid);
    }

    private void runsOn(CallTestStore withStore) throws Exception {
        call(withStore, "board");
        inCall("avery");
        inCall("ada");
        inCall("callmentor");

        steer("ada", "start", FOUR).andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(true))
                .andExpect(jsonPath("$.index").value(0))
                .andExpect(jsonPath("$.sections[1].key").value("blockers"))
                .andExpect(jsonPath("$.sections[1].minutes").value(10))
                .andExpect(jsonPath("$.endsAt").value("2026-11-22T12:05:00Z"));
        steer("callmentor", "next", null).andExpect(status().isOk()).andExpect(jsonPath("$.index").value(1));
        read("niko").andExpect(status().isOk())
                .andExpect(jsonPath("$.index").value(1))
                .andExpect(jsonPath("$.endsAt").value("2026-11-22T12:10:00Z"));
        steer("avery", "stop", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(false))
                .andExpect(jsonPath("$.endsAt").doesNotExist());
        steer("ada", "next", null).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("AGENDA_NOT_RUNNING"));
    }

    @Test
    void theTeamItsMentorAndTheTeacherRunItOnGalene() throws Exception {
        runsOn(new CallTestStore());
    }

    @Test
    void theTeamItsMentorAndTheTeacherRunItOnTheMesh() throws Exception {
        runsOn(CallTestStore.mesh());
    }

    @Test
    void anOrdinaryCallHasNoAgenda() throws Exception {
        call(new CallTestStore(), "meeting");
        inCall("ada");

        steer("ada", "start", FOUR).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("NOT_A_BOARD_CALL"));
        read("ada").andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("NOT_A_BOARD_CALL"));
    }

    @Test
    void everyRefusalSaysWhy() throws Exception {
        call(new CallTestStore(), "board");
        inCall("avery");
        inCall("ada");

        steer("niko", "start", FOUR).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_IN_CALL"));
        steer("stranger", "start", FOUR).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MEMBER"));
        read("stranger").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MEMBER"));
        steer("ada", "start", "{\"sections\":[{\"key\":\"wins\",\"minutes\":45}]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("BAD_AGENDA"));
        steer("ada", "start", null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("BAD_AGENDA"));
        steer("ada", "next", null).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("AGENDA_NOT_RUNNING"));
        steer("ada", "rewind", null).andExpect(status().isNotFound());
        send(get("/api/calls/999/agenda"), "ada").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("CALL_NOT_FOUND"));
        mvc.perform(get("/api/calls/" + room.getId() + "/agenda").header("Origin", ORIGIN).header("X-Origin", "client"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/calls/" + room.getId() + "/agenda")
                .principal(CallTestStore.login(store.people.findByUid("ada"))).header("Origin", "https://elsewhere.example"))
                .andExpect(status().isForbidden());
    }

    @Test
    void aMentorKeptOutOfATeamsChatIsKeptOutOfItsAgenda() throws Exception {
        call(new CallTestStore(), "board");
        room = store.service.openFor(store.people.findByUid("ada"), CallContextType.GROUP, "13", "board");

        read("callmentor").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MEMBER"));
    }
}
