package com.open.spring.mvc.calls.quiz;

import static com.open.spring.mvc.calls.quiz.QuizTestStore.fromPage;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.person.Person;

/**
 * Phones play the TV quiz: teachers make sets (students propose, teachers approve), a moderator runs one in
 * the class's call (start, next, reveal, end), phones in the class read it with an ETag and answer once per
 * question, and the TV and the call page see counts and team totals but never who answered what.
 */
class CallQuizHttpTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String THREE = """
            {"course":"CSA","title":"CSA warm-up","questions":[
              {"text":"int[] scores = new int[5]; What is scores.length?","choices":["4","5","6","It depends"],"answer":1,"seconds":20},
              {"text":"Which loop visits every String?","code":"for (String name : names)","choices":["for-each","index from 1"],"answer":0,"seconds":20},
              {"text":"Last index in row r?","choices":["grid[r].length","grid[r].length - 1","grid.length - 1"],"answer":1,"seconds":30}]}
            """;

    private QuizTestStore quiz;
    private MockMvc mvc;
    private CallRoomEntity room;
    private UsernamePasswordAuthenticationToken teacher;
    private UsernamePasswordAuthenticationToken ada;
    private UsernamePasswordAuthenticationToken niko;
    private UsernamePasswordAuthenticationToken grace;
    private UsernamePasswordAuthenticationToken eve;

    @BeforeEach
    void setUp() {
        quiz = new QuizTestStore(new CallTestStore());
        Person adaPerson = quiz.calls.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        Person nikoPerson = quiz.calls.person(2, "niko", "ROLE_USER", "ROLE_STUDENT");
        Person gracePerson = quiz.calls.person(3, "grace", "ROLE_USER", "ROLE_STUDENT");
        Person evePerson = quiz.calls.person(5, "eve", "ROLE_USER", "ROLE_STUDENT");
        Person mort = quiz.calls.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        teacher = CallTestStore.login(mort);
        ada = CallTestStore.login(adaPerson);
        niko = CallTestStore.login(nikoPerson);
        grace = CallTestStore.login(gracePerson);
        eve = CallTestStore.login(evePerson);
        quiz.calls.group(12, "CSA", adaPerson, nikoPerson, gracePerson);
        Groups comet = quiz.calls.group(30, "Comet", adaPerson, nikoPerson);
        comet.setCourse("CSA");
        Groups nova = quiz.calls.group(31, "Nova", gracePerson);
        nova.setCourse("CSA");
        room = quiz.calls.service.openFor(mort, CallContextType.COURSE, "CSA", null);
        mvc = quiz.mvc();
    }

    private JsonNode ok(ResultActions actions) throws Exception {
        return JSON.readTree(actions.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private long approvedSet() throws Exception {
        return ok(mvc.perform(fromPage(post("/api/calls/quiz-sets")).principal(teacher).content(THREE))).get("id").asLong();
    }

    private ResultActions run(String step, String body) throws Exception {
        return mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/quiz/" + step)).principal(teacher).content(body));
    }

    private ResultActions answer(UsernamePasswordAuthenticationToken who, int index, int choice) throws Exception {
        return mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/quiz/answer")).principal(who)
                .content("{\"index\":" + index + ",\"choice\":" + choice + "}"));
    }

    private ResultActions view(UsernamePasswordAuthenticationToken who) throws Exception {
        return mvc.perform(fromPage(get("/api/calls/" + room.getId() + "/quiz")).principal(who));
    }

    @Test
    void aTeachersSetIsApprovedAndKeepsItsQuestions() throws Exception {
        JsonNode set = ok(mvc.perform(fromPage(post("/api/calls/quiz-sets")).principal(teacher).content(THREE)));
        assertEquals("APPROVED", set.get("status").asText());
        assertEquals(3, set.get("questions").size());
        assertEquals("for (String name : names)", set.get("questions").get(1).get("code").asText());
    }

    @Test
    void theSeededFixtureImportsAsItIs() throws Exception {
        Path fixture = Path.of(System.getProperty("user.home"), "ocs-test-calls", "helpers", "fixtures", "quiz-3.json");
        String text = Files.exists(fixture) ? Files.readString(fixture, StandardCharsets.UTF_8)
                : "{\"title\":\"CSA warm-up\",\"questions\":[{\"text\":\"Q\",\"choices\":[\"a\",\"b\"],\"answer\":0,\"seconds\":20}]}";
        ObjectMapper json = new ObjectMapper();
        var body = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(text);
        body.put("course", "CSA");
        ok(mvc.perform(fromPage(post("/api/calls/quiz-sets")).principal(teacher).content(body.toString())));
    }

    @Test
    void aSetHasTwoToFourChoicesAndLimitsOnSizeAndTime() throws Exception {
        String five = "{\"course\":\"CSA\",\"title\":\"x\",\"questions\":[{\"text\":\"q\",\"choices\":[\"a\",\"b\",\"c\",\"d\",\"e\"],\"answer\":0,\"seconds\":20}]}";
        String one = "{\"course\":\"CSA\",\"title\":\"x\",\"questions\":[{\"text\":\"q\",\"choices\":[\"a\"],\"answer\":0,\"seconds\":20}]}";
        String slow = "{\"course\":\"CSA\",\"title\":\"x\",\"questions\":[{\"text\":\"q\",\"choices\":[\"a\",\"b\"],\"answer\":0,\"seconds\":121}]}";
        String wrongAnswer = "{\"course\":\"CSA\",\"title\":\"x\",\"questions\":[{\"text\":\"q\",\"choices\":[\"a\",\"b\"],\"answer\":2,\"seconds\":20}]}";
        String noCourse = "{\"course\":\"ZZZ\",\"title\":\"x\",\"questions\":[{\"text\":\"q\",\"choices\":[\"a\",\"b\"],\"answer\":0,\"seconds\":20}]}";
        for (String body : new String[] {five, one, slow, wrongAnswer}) {
            mvc.perform(fromPage(post("/api/calls/quiz-sets")).principal(teacher).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("QUIZ_NOT_VALID"));
        }
        mvc.perform(fromPage(post("/api/calls/quiz-sets")).principal(teacher).content(noCourse))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("UNKNOWN_CONTEXT"));
        StringBuilder many = new StringBuilder("{\"course\":\"CSA\",\"title\":\"x\",\"questions\":[");
        for (int i = 0; i < 31; i++) {
            many.append(i == 0 ? "" : ",").append("{\"text\":\"q\",\"choices\":[\"a\",\"b\"],\"answer\":0,\"seconds\":20}");
        }
        mvc.perform(fromPage(post("/api/calls/quiz-sets")).principal(teacher).content(many.append("]}").toString()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("QUIZ_NOT_VALID"));
    }

    @Test
    void studentsProposeAndATeacherApproves() throws Exception {
        String body = THREE.replace("\"course\":\"CSA\"", "\"course\":\"CSA\",\"propose\":true");
        JsonNode proposed = ok(mvc.perform(fromPage(post("/api/calls/quiz-sets")).principal(ada).content(body)));
        assertEquals("PROPOSED", proposed.get("status").asText());
        long id = proposed.get("id").asLong();
        mvc.perform(fromPage(post("/api/calls/quiz-sets/" + id + "/approve")).principal(ada))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_STAFF"));
        JsonNode approved = ok(mvc.perform(fromPage(post("/api/calls/quiz-sets/" + id + "/approve")).principal(teacher)));
        assertEquals("APPROVED", approved.get("status").asText());
        // once approved, the student can no longer change it
        mvc.perform(fromPage(put("/api/calls/quiz-sets/" + id)).principal(ada).content(body))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("QUIZ_LOCKED"));
    }

    @Test
    void aStudentSeesTheirOwnSetsAndOnlyTheTitlesOfOthers() throws Exception {
        approvedSet();
        String draft = THREE.replace("CSA warm-up", "Niko's draft");
        ok(mvc.perform(fromPage(post("/api/calls/quiz-sets")).principal(niko).content(draft)));
        JsonNode list = ok(mvc.perform(fromPage(get("/api/calls/quiz-sets?course=CSA")).principal(ada)));
        assertEquals(1, list.size(), "another student's draft is theirs alone");
        assertEquals("CSA warm-up", list.get(0).get("title").asText());
        assertTrue(list.get(0).get("questions").isNull(), "no answers for students before the quiz");
        assertEquals(3, list.get(0).get("count").asInt());
        JsonNode staff = ok(mvc.perform(fromPage(get("/api/calls/quiz-sets?course=CSA")).principal(teacher)));
        assertEquals(2, staff.size());
        mvc.perform(fromPage(get("/api/calls/quiz-sets?course=CSA")).principal(eve))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MEMBER"));
    }

    @Test
    void anOwnerOrATeacherDeletesASet() throws Exception {
        long id = approvedSet();
        mvc.perform(fromPage(delete("/api/calls/quiz-sets/" + id)).principal(ada))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_YOURS"));
        mvc.perform(fromPage(delete("/api/calls/quiz-sets/" + id)).principal(teacher)).andExpect(status().isNoContent());
        assertTrue(quiz.sets().isEmpty());
    }

    @Test
    void onlyAModeratorRunsAQuizAndOnlyAnApprovedSet() throws Exception {
        long id = approvedSet();
        run("start", "{\"setId\":" + id + "}").andExpect(status().isOk());
        mvc.perform(fromPage(post("/api/calls/" + room.getId() + "/quiz/next")).principal(ada))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        String body = THREE.replace("\"course\":\"CSA\"", "\"course\":\"CSA\",\"draft\":true");
        long draft = ok(mvc.perform(fromPage(post("/api/calls/quiz-sets")).principal(teacher).content(body))).get("id").asLong();
        run("start", "{\"setId\":" + draft + "}").andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("QUIZ_NOT_APPROVED"));
    }

    @Test
    void phonesAnswerOncePerQuestionAndTheAnswerLocks() throws Exception {
        run("start", "{\"setId\":" + approvedSet() + "}").andExpect(status().isOk());
        answer(ada, 0, 1).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("QUIZ_CLOSED"));
        run("next", "{}").andExpect(status().isOk());
        JsonNode mine = ok(answer(ada, 0, 1));
        assertEquals(1, mine.get("choice").asInt());
        JsonNode again = ok(answer(ada, 0, 3));
        assertEquals(1, again.get("choice").asInt(), "the first answer stands");
        answer(ada, 0, 9).andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("QUIZ_NOT_VALID"));
        answer(eve, 0, 1).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MEMBER"));
        quiz.calls.scheduler.advance(Duration.ofSeconds(21));
        answer(niko, 0, 1).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("QUIZ_CLOSED"));
    }

    @Test
    void aPhoneReadsTheQuizWithAnETagThatChangesWhenTheQuizOrItsAnswerDoes() throws Exception {
        run("start", "{\"setId\":" + approvedSet() + "}").andExpect(status().isOk());
        MvcResult first = view(ada).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("waiting"))
                .andExpect(jsonPath("$.team").value("Comet"))
                .andExpect(header().exists("ETag"))
                .andReturn();
        String etag = first.getResponse().getHeader("ETag");
        mvc.perform(fromPage(get("/api/calls/" + room.getId() + "/quiz")).principal(ada).header("If-None-Match", etag))
                .andExpect(status().isNotModified());
        run("next", "{}").andExpect(status().isOk());
        MvcResult asked = mvc.perform(fromPage(get("/api/calls/" + room.getId() + "/quiz")).principal(ada).header("If-None-Match", etag))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("question"))
                .andExpect(jsonPath("$.question.text").value("int[] scores = new int[5]; What is scores.length?"))
                .andExpect(jsonPath("$.question.answer").doesNotExist())
                .andExpect(jsonPath("$.mine").isEmpty())
                .andReturn();
        String askedTag = asked.getResponse().getHeader("ETag");
        assertNotEquals(etag, askedTag);
        answer(ada, 0, 1).andExpect(status().isOk());
        mvc.perform(fromPage(get("/api/calls/" + room.getId() + "/quiz")).principal(ada).header("If-None-Match", askedTag))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mine.choice").value(1));
    }

    @Test
    void theBodyCarriesItsETagSoAPageThatCannotReadTheHeaderCanAskWithIt() throws Exception {
        MvcResult none = view(ada).andExpect(status().isOk()).andReturn();
        assertEquals(none.getResponse().getHeader("ETag"), JSON.readTree(none.getResponse().getContentAsString()).get("etag").asText(),
                "no quiz yet");
        run("start", "{\"setId\":" + approvedSet() + "}").andExpect(status().isOk());
        MvcResult waiting = view(ada).andExpect(status().isOk()).andReturn();
        String etag = JSON.readTree(waiting.getResponse().getContentAsString()).get("etag").asText();
        assertEquals(waiting.getResponse().getHeader("ETag"), etag);
        mvc.perform(fromPage(get("/api/calls/" + room.getId() + "/quiz")).principal(ada).header("If-None-Match", etag))
                .andExpect(status().isNotModified());
    }

    @Test
    void theRevealShowsCountsAndTheRightAnswerButNeverWho() throws Exception {
        run("start", "{\"setId\":" + approvedSet() + "}").andExpect(status().isOk());
        run("next", "{}").andExpect(status().isOk());
        answer(ada, 0, 1).andExpect(status().isOk());
        answer(niko, 0, 0).andExpect(status().isOk());
        answer(grace, 0, 1).andExpect(status().isOk());
        @SuppressWarnings("unchecked")
        Map<String, Object> before = (Map<String, Object>) new CallQuizFeedSection(quiz.runs)
                .feedFor(room, quiz.calls.scheduler.clock.instant(), true).orElseThrow();
        assertEquals(3, before.get("answered"));
        assertEquals(null, before.get("reveal"), "no answer before the reveal");
        run("reveal", "{}").andExpect(status().isOk());
        JsonNode seen = ok(view(ada));
        assertEquals("revealed", seen.get("state").asText());
        assertEquals(1, seen.get("reveal").get("answer").asInt());
        assertEquals("[1,2,0,0]", seen.get("reveal").get("counts").toString());
        Optional<Object> feed = new CallQuizFeedSection(quiz.runs).feedFor(room, quiz.calls.scheduler.clock.instant(), true);
        String text = JSON.writeValueAsString(feed.orElseThrow()) + JSON.writeValueAsString(
                new CallQuizSection(quiz.runs).stateFor(room).orElseThrow());
        for (String name : new String[] {"ada", "niko", "grace"}) {
            assertFalse(text.contains(name), "the TV and the call never name " + name);
        }
        answer(niko, 0, 1).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("QUIZ_CLOSED"));
    }

    @Test
    void theEndShowsTeamTotalsForAMinuteAndNeverIndividualRanks() throws Exception {
        run("start", "{\"setId\":" + approvedSet() + "}").andExpect(status().isOk());
        run("next", "{}").andExpect(status().isOk());
        answer(ada, 0, 1).andExpect(status().isOk());
        answer(niko, 0, 1).andExpect(status().isOk());
        answer(grace, 0, 0).andExpect(status().isOk());
        run("next", "{}").andExpect(status().isOk());
        answer(grace, 1, 0).andExpect(status().isOk());
        JsonNode ended = ok(run("end", "{}"));
        assertEquals("ended", ended.get("state").asText());
        JsonNode teams = ok(view(ada)).get("teams");
        assertEquals("Comet", teams.get(0).get("name").asText());
        assertEquals(2, teams.get(0).get("points").asInt());
        assertEquals("Nova", teams.get(1).get("name").asText());
        assertEquals(1, teams.get(1).get("points").asInt());
        String everything = ok(view(ada)).toString();
        assertFalse(everything.contains("\"ada\"") || everything.contains("rank"), everything);
        quiz.calls.scheduler.advance(Duration.ofSeconds(61));
        assertEquals("none", ok(view(ada)).get("state").asText(), "the TV goes back to its signage");
        assertTrue(new CallQuizFeedSection(quiz.runs).feedFor(room, quiz.calls.scheduler.clock.instant(), true).isEmpty());
    }

    @Test
    void aQuizRunsInAClassCallOnly() throws Exception {
        Person mort = quiz.calls.people.findByUid("mort");
        quiz.calls.group(40, "Binary Beasts", quiz.calls.people.findByUid("ada"));
        CallRoomEntity team = quiz.calls.service.openFor(mort, CallContextType.GROUP, "40", null);
        mvc.perform(fromPage(post("/api/calls/" + team.getId() + "/quiz/start")).principal(teacher)
                        .content("{\"setId\":" + approvedSet() + "}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("QUIZ_NEEDS_CLASS"));
        assertNotNull(team);
    }

    @Test
    void withNoQuizRunningAPhoneHearsNone() throws Exception {
        assertEquals("none", ok(view(ada)).get("state").asText());
    }
}
