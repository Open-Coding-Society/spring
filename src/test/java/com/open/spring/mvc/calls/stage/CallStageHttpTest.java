package com.open.spring.mvc.calls.stage;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.person.Person;

/**
 * PUT /api/calls/{id}/stage/lineup, POST /api/calls/{id}/stage/{action} and GET /api/calls/{id}/stage
 * as the pages call them: who may, the answers and every refusal's reason.
 */
class CallStageHttpTest {

    private static final String ORIGIN = "http://localhost:4500";

    private StageTestCall call;
    private MockMvc mvc;

    private void setUp(StageTestCall testCall) {
        call = testCall;
        CallApiRestController calls = call.store.controller();
        mvc = MockMvcBuilders.standaloneSetup(new CallStageApiRestController(calls, call.stage))
                .setControllerAdvice(call.store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Person person) throws Exception {
        return mvc.perform(request.principal(CallTestStore.login(person)).header("Origin", ORIGIN)
                .header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON));
    }

    private ResultActions lineup(Person person, String body) throws Exception {
        return send(put("/api/calls/" + call.id() + "/stage/lineup").content(body), person);
    }

    private ResultActions act(Person person, String action) throws Exception {
        return send(post("/api/calls/" + call.id() + "/stage/" + action), person);
    }

    @Test
    void aTeacherBuildsTheLineupStartsAndMovesOn() throws Exception {
        setUp(StageTestCall.galene());

        lineup(call.teacher, "[{\"label\":\"Team Comet\",\"identity\":null,\"minutes\":1},"
                + "{\"label\":\"Team Nova\",\"minutes\":2,\"topic\":\"/capstone/nova/\"}]")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canRun").value(true))
                .andExpect(jsonPath("$.serverTime").isString())
                .andExpect(jsonPath("$.stage.lineup[0].label").value("Team Comet"))
                .andExpect(jsonPath("$.stage.lineup[1].topic").value("/capstone/nova/"))
                .andExpect(jsonPath("$.stage.current").value(-1));
        act(call.teacher, "start").andExpect(status().isOk()).andExpect(jsonPath("$.stage.current").value(0));
        act(call.teacher, "next").andExpect(status().isOk()).andExpect(jsonPath("$.stage.current").value(1));
        send(get("/api/calls/" + call.id() + "/stage"), call.teacher)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stage.lineup", Matchers.hasSize(2)))
                .andExpect(jsonPath("$.stage.endsAt").isString());
    }

    @Test
    void aStudentReadsTheStageButCannotRunIt() throws Exception {
        setUp(StageTestCall.galene());
        lineup(call.teacher, "[{\"label\":\"Team Comet\",\"minutes\":1}]").andExpect(status().isOk());

        send(get("/api/calls/" + call.id() + "/stage"), call.ada)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canRun").value(false))
                .andExpect(jsonPath("$.stage.lineup[0].label").value("Team Comet"));
        act(call.ada, "next").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        lineup(call.ada, "[]").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
    }

    @Test
    void someoneOutsideTheRoomCannotReadIt() throws Exception {
        setUp(StageTestCall.galene());

        send(get("/api/calls/" + call.id() + "/stage"), call.stranger)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_MEMBER"));
    }

    @Test
    void theRefusalsHaveTheirReasons() throws Exception {
        setUp(StageTestCall.mesh());
        call.settings.setMaxLineup(2);

        lineup(call.teacher, "[{\"label\":\"A\"},{\"label\":\"B\"},{\"label\":\"C\"}]")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("LINEUP_TOO_LONG"));
        lineup(call.teacher, "{\"label\":\"not a list\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("invalid_body"));
        lineup(call.teacher, "[{\"label\":\"A\",\"minutes\":\"lots\"}]")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("invalid_body"));
        act(call.teacher, "start").andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("NOT_ON_STAGE"));
        act(call.teacher, "dance").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("UNKNOWN_ACTION"));
        send(get("/api/calls/999/stage"), call.teacher)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("CALL_NOT_FOUND"));
    }

    @Test
    void clearAnswersAnEmptyStage() throws Exception {
        setUp(StageTestCall.mesh());
        lineup(call.teacher, "[{\"label\":\"Team Comet\",\"minutes\":1}]").andExpect(status().isOk());
        act(call.teacher, "start").andExpect(status().isOk());

        act(call.teacher, "clear").andExpect(status().isOk()).andExpect(jsonPath("$.stage").isEmpty());
    }

    @Test
    void aPageFromAnotherSiteIsTurnedAway() throws Exception {
        setUp(StageTestCall.galene());

        mvc.perform(get("/api/calls/" + call.id() + "/stage").principal(CallTestStore.login(call.teacher))
                .header("Origin", "https://evil.example").header("X-Origin", "client"))
                .andExpect(status().isForbidden());
    }
}
