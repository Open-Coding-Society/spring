package com.open.spring.mvc.calls.quiz;

import static com.open.spring.mvc.calls.quiz.QuizTestStore.fromPage;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.person.Person;

/**
 * Paper answer cards: a teacher gives each student in a class a numbered card; in a quiz the teacher's
 * phone reads the cards held up (or taps them in) and their answers count as those students' own, once per
 * question, the same as a phone's. A card nobody holds is reported back, never guessed.
 */
class CallQuizCardsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SET = """
            {"course":"CSA","title":"Cards","questions":[
              {"text":"q1","choices":["a","b","c","d"],"answer":2,"seconds":30}]}
            """;

    private QuizTestStore quiz;
    private MockMvc mvc;
    private CallRoomEntity room;
    private UsernamePasswordAuthenticationToken teacher;
    private UsernamePasswordAuthenticationToken ada;

    @BeforeEach
    void setUp() {
        quiz = new QuizTestStore(new CallTestStore());
        Person adaPerson = quiz.calls.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person niko = quiz.calls.person(2, "niko", "ROLE_USER", "ROLE_STUDENT");
        quiz.calls.person(5, "eve", "ROLE_USER", "ROLE_STUDENT");
        Person mort = quiz.calls.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        teacher = CallTestStore.login(mort);
        ada = CallTestStore.login(adaPerson);
        quiz.calls.group(12, "CSA", adaPerson, niko);
        room = quiz.calls.service.openFor(mort, CallContextType.COURSE, "CSA", null);
        mvc = quiz.mvc();
    }

    private ResultActions assign(UsernamePasswordAuthenticationToken who, String body) throws Exception {
        return mvc.perform(fromPage(put("/api/calls/quiz/cards")).principal(who).content(body));
    }

    private JsonNode ok(ResultActions actions) throws Exception {
        return JSON.readTree(actions.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @Test
    void aTeacherGivesCardsToTheClassAndReadsTheListBack() throws Exception {
        JsonNode answer = ok(assign(teacher, "{\"course\":\"CSA\",\"assignments\":[{\"card\":1,\"uid\":\"ada\"},{\"card\":2,\"uid\":\"niko\"}]}"));
        assertEquals(2, answer.get("cards").size());
        ok(mvc.perform(fromPage(get("/api/calls/quiz/cards?course=CSA")).principal(teacher)));
        mvc.perform(fromPage(get("/api/calls/quiz/cards?course=CSA")).principal(teacher))
                .andExpect(jsonPath("$.cards[0].card").value(1))
                .andExpect(jsonPath("$.cards[0].uid").value("ada"))
                .andExpect(jsonPath("$.cards[1].name").value("niko"));
        // a new list replaces the old one
        ok(assign(teacher, "{\"course\":\"CSA\",\"assignments\":[{\"card\":7,\"uid\":\"ada\"}]}"));
        assertEquals(1, quiz.cards().size());
        assertEquals(7, quiz.cards().get(0).getCardNumber());
    }

    @Test
    void onlyStaffGiveOutCardsAndOnlyToStudentsInTheClass() throws Exception {
        assign(ada, "{\"course\":\"CSA\",\"assignments\":[]}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_STAFF"));
        assign(teacher, "{\"course\":\"CSA\",\"assignments\":[{\"card\":1,\"uid\":\"eve\"}]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("CARDS_NOT_VALID"));
        assign(teacher, "{\"course\":\"CSA\",\"assignments\":[{\"card\":1,\"uid\":\"ada\"},{\"card\":1,\"uid\":\"niko\"}]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("CARDS_NOT_VALID"));
        assign(teacher, "{\"course\":\"CSA\",\"assignments\":[{\"card\":0,\"uid\":\"ada\"}]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("CARDS_NOT_VALID"));
    }

    @Test
    void cardsHeldUpCountAsTheirStudentsAnswersOnce() throws Exception {
        ok(assign(teacher, "{\"course\":\"CSA\",\"assignments\":[{\"card\":1,\"uid\":\"ada\"},{\"card\":2,\"uid\":\"niko\"}]}"));
        long set = ok(mvc.perform(fromPage(post("/api/calls/quiz-sets")).principal(teacher).content(SET))).get("id").asLong();
        ok(mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/quiz/start")).principal(teacher).content("{\"setId\":" + set + "}")));
        ok(mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/quiz/next")).principal(teacher).content("{}")));
        // ada answered on her phone first: her card can't change it
        ok(mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/quiz/answer")).principal(ada)
                .content("{\"index\":0,\"choice\":2}")));
        JsonNode read = ok(mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/quiz/card-answers")).principal(teacher)
                .content("{\"index\":0,\"answers\":[{\"card\":1,\"choice\":0},{\"card\":2,\"choice\":2},{\"card\":9,\"choice\":1}]}")));
        assertEquals(1, read.get("counted").asInt());
        assertEquals("[9]", read.get("unassigned").toString());
        assertEquals("[1]", read.get("already").toString());
        ok(mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/quiz/reveal")).principal(teacher).content("{}")));
        mvc.perform(fromPage(get("/api/calls/" + room.getId() + "/quiz")).principal(ada))
                .andExpect(jsonPath("$.reveal.counts[2]").value(2))
                .andExpect(jsonPath("$.answered").value(2));
    }

    @Test
    void onlyAModeratorReadsCards() throws Exception {
        mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/quiz/card-answers")).principal(ada)
                        .content("{\"index\":0,\"answers\":[]}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
    }
}
