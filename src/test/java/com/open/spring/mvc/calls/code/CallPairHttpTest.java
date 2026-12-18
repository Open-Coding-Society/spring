package com.open.spring.mvc.calls.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.video.InCallTestCall;
import com.open.spring.mvc.person.Person;

/**
 * Pair mode: PUT /api/calls/{id}/pair starts it from the team members in the call (the mentor and the teacher
 * navigate unless mentorCanDrive), moves to the next driver (skipping anyone who left; a rejoiner keeps their
 * place), pauses and resumes the turn's clock; DELETE ends it. PAIR_NEEDS_TWO with fewer than two drivers. The TV
 * gets the countdown only. Galène and the mesh.
 */
class CallPairHttpTest {

    private final ObjectMapper json = new ObjectMapper();
    private InCallTestCall call;
    private CallPairs pairs;

    private void setUp(InCallTestCall testCall) {
        call = testCall;
        pairs = new CallPairs(call.seats, call.store.presence, call.store.directory, new CallPairSettings(), call.store.scheduler.clock);
        call.store.with(new CallPairSections(pairs));
        call.serve(new CallPairController(call.calls(), pairs));
        call.joins(call.teacher);
        call.joins(call.mentor);
    }

    private ResultActions act(Person person, String body) throws Exception {
        return call.send(put("/api/calls/" + call.id() + "/pair").content(body), person);
    }

    private void leaves(Person person) {
        call.store.connections.left(call.roomName(), "c-" + person.getUid(), InCallTestCall.identity(person));
    }

    @Test
    void theTeamDrivesInTurnWhileTheMentorAndTeacherNavigate() throws Exception {
        for (InCallTestCall testCall : new InCallTestCall[] {InCallTestCall.galene(), InCallTestCall.mesh()}) {
            setUp(testCall);
            call.joins(call.ada);
            call.joins(call.niko);
            String ada = InCallTestCall.identity(call.ada);
            String niko = InCallTestCall.identity(call.niko);
            act(call.ada, "{\"action\":\"start\"}").andExpect(status().isOk())
                    .andExpect(jsonPath("$.order.length()").value(2))
                    .andExpect(jsonPath("$.order[0]").value(ada))
                    .andExpect(jsonPath("$.order[1]").value(niko))
                    .andExpect(jsonPath("$.driver").value(ada))
                    .andExpect(jsonPath("$.minutes").value(7))
                    .andExpect(jsonPath("$.paused").value(false));
            call.store.scheduler.advance(Duration.ofMinutes(7));
            act(call.mentor, "{\"action\":\"next\"}").andExpect(status().isOk()).andExpect(jsonPath("$.driver").value(niko));
            act(call.teacher, "{\"action\":\"next\"}").andExpect(status().isOk()).andExpect(jsonPath("$.driver").value(ada));
            @SuppressWarnings("unchecked")
            Map<String, Object> section = new ObjectMapper().convertValue(call.store.directory.current(call.roomName()).get("pair"), Map.class);
            assertEquals(ada, section.get("driver"));
        }
    }

    @Test
    void fewerThanTwoDriversIsPairNeedsTwoAndTheMentorDrivesOnlyWhenAllowed() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.ada);
        act(call.ada, "{\"action\":\"start\"}").andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("PAIR_NEEDS_TWO"));
        act(call.ada, "{\"action\":\"start\",\"mentorCanDrive\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.order").value(org.hamcrest.Matchers.hasItem(InCallTestCall.identity(call.mentor))))
                .andExpect(jsonPath("$.mentorCanDrive").value(true));
        act(call.ada, "{\"action\":\"start\",\"order\":[\"" + InCallTestCall.identity(call.teacher) + "\",\""
                + InCallTestCall.identity(call.ada) + "\"]}").andExpect(status().isBadRequest());
        act(call.stranger, "{\"action\":\"next\"}").andExpect(status().isForbidden());
    }

    @Test
    void nextSkipsSomeoneWhoLeftAndARejoinerKeepsTheirPlace() throws Exception {
        setUp(InCallTestCall.mesh());
        call.joins(call.ada);
        call.joins(call.niko);
        String ada = InCallTestCall.identity(call.ada);
        String niko = InCallTestCall.identity(call.niko);
        act(call.ada, "{\"action\":\"start\",\"order\":[\"" + ada + "\",\"" + niko + "\"]}").andExpect(status().isOk());
        leaves(call.niko);
        act(call.ada, "{\"action\":\"next\"}").andExpect(status().isOk()).andExpect(jsonPath("$.driver").value(ada))
                .andExpect(jsonPath("$.order[1]").value(niko));
        call.joins(call.niko);
        act(call.ada, "{\"action\":\"next\"}").andExpect(status().isOk()).andExpect(jsonPath("$.driver").value(niko));
    }

    @Test
    void pauseHoldsTheClockAndResumeGivesTheRestOfTheTurn() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.ada);
        call.joins(call.niko);
        act(call.ada, "{\"action\":\"start\"}").andExpect(status().isOk());
        call.store.scheduler.advance(Duration.ofMinutes(2));
        act(call.ada, "{\"action\":\"pause\"}").andExpect(status().isOk()).andExpect(jsonPath("$.paused").value(true))
                .andExpect(jsonPath("$.remainingMs").value(300_000));
        call.store.scheduler.advance(Duration.ofMinutes(10));
        String resumed = act(call.niko, "{\"action\":\"resume\"}").andExpect(status().isOk()).andExpect(jsonPath("$.paused").value(false))
                .andReturn().getResponse().getContentAsString();
        String endsAt = json.readTree(resumed).get("turnEndsAt").asText();
        assertEquals(call.store.scheduler.clock.instant().plus(Duration.ofMinutes(5)), java.time.Instant.parse(endsAt));

        Map<String, Object> tv = pairs.forTv(call.roomName()).orElseThrow();
        String feed = json.writeValueAsString(tv);
        assertFalse(feed.contains(InCallTestCall.identity(call.ada)), "no identity on the TV");
        assertFalse(feed.contains(InCallTestCall.identity(call.niko)), "no identity on the TV");
        call.send(delete("/api/calls/" + call.id() + "/pair"), call.niko).andExpect(status().isNoContent());
        assertTrue(pairs.forTv(call.roomName()).isEmpty());
    }
}
