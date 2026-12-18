package com.open.spring.mvc.calls.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.relay.CallRelayRestController;
import com.open.spring.mvc.calls.video.InCallTestCall;
import com.open.spring.mvc.person.Person;

/**
 * Review notes in a pull request walkthrough: anyone in the call posts a note on a line of the new side of a file
 * in the pull request being walked through (relay channel review). Spring writes it into the call's chat as a
 * record line by its author, [[review|<permalink at headSha>]] <text>, and keeps the walkthrough's notes in the
 * room's review section so every laptop marks the line. No name goes in the text; the TV never shows notes.
 */
class CallReviewChannelTest {

    private static final String PULL = "https://github.com/ocs-demo/comm-and-cap/pull/7";
    private static final String BASE = "https://github.com/ocs-demo/comm-and-cap/blob/" + CodeTogetherCall.SHA;

    private InCallTestCall call;
    private CodeTogetherCall github;
    private CallReviews reviews;
    private final List<String> chat = new ArrayList<>();

    private void setUp() {
        call = InCallTestCall.galene();
        github = CodeTogetherCall.on(call, "").withMainAndPull7();
        reviews = new CallReviews(github.walks, call.seats, call.store.directory,
                (room, author, line) -> chat.add(author.getUid() + " " + line));
        call.store.with(new CallReviewSections(reviews));
        call.store.with(new CallReviewChannel(reviews, call.seats));
        call.serve(new CallRelayRestController(call.calls(), call.store.relay));
        call.joins(call.teacher);
        call.joins(call.mentor);
        call.joins(call.ada);
    }

    private void walk(Person person) throws Exception {
        github.send(put("/api/calls/" + call.id() + "/walk").content("{\"url\":\"" + PULL + "\"}"), person).andExpect(status().isOk());
    }

    private ResultActions note(Person person, String payload) throws Exception {
        call.store.scheduler.advance(Duration.ofSeconds(3));
        return call.send(post("/api/calls/relay").content("{\"callId\":" + call.id() + ",\"channel\":\"review\",\"payload\":" + payload + "}"), person);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> notes() {
        Object section = call.store.directory.current(call.roomName()).get("review");
        if (section == null) {
            return List.of();
        }
        return (List<Map<String, Object>>) new ObjectMapper().convertValue(section, Map.class).get("notes");
    }

    @Test
    void aNoteGoesToTheChatAsItsAuthorsReviewLineAndToEveryLaptop() throws Exception {
        setUp();
        walk(call.ada);
        note(call.mentor, "{\"path\":\"src/planner/Planner.java\",\"line\":\"R10\",\"text\":\"  Name it for\\nthe   week  \"}")
                .andExpect(status().isNoContent());

        assertEquals(List.of(call.mentor.getUid() + " [[review|" + BASE + "/src/planner/Planner.java#L10]] Name it for the week"), chat);
        List<Map<String, Object>> notes = notes();
        assertEquals(1, notes.size());
        assertEquals("src/planner/Planner.java", notes.get(0).get("path"));
        assertEquals("R10", notes.get(0).get("line"));
        assertEquals("Name it for the week", notes.get(0).get("text"));
        assertEquals("mentor", notes.get(0).get("role"));
        assertEquals(java.util.Set.of("id", "path", "line", "text", "role"), notes.get(0).keySet(), "a role, never a name or an identity");
        assertFalse(CallDisplayFeedSection.class.isAssignableFrom(CallReviewSections.class), "the TV never gets notes");
    }

    @Test
    void aNoteNeedsAWalkthroughAndALineOnTheNewSideOfOneOfItsFiles() throws Exception {
        setUp();
        note(call.ada, "{\"path\":\"src/planner/Planner.java\",\"line\":\"R10\",\"text\":\"x\"}").andExpect(status().isConflict());
        walk(call.ada);
        note(call.ada, "{\"path\":\"src/Other.java\",\"line\":\"R10\",\"text\":\"x\"}").andExpect(status().isBadRequest());
        note(call.ada, "{\"path\":\"src/planner/Planner.java\",\"line\":\"L10\",\"text\":\"x\"}").andExpect(status().isBadRequest());
        note(call.ada, "{\"path\":\"src/planner/Planner.java\",\"line\":\"R99\",\"text\":\"x\"}").andExpect(status().isBadRequest());
        note(call.ada, "{\"path\":\"src/planner/Planner.java\",\"line\":\"R10\",\"text\":\"  \\n \"}").andExpect(status().isBadRequest());
        note(call.ada, "{\"path\":\"src/planner/WeekView.java\",\"line\":\"R2\",\"text\":\"" + "x".repeat(400) + "\"}")
                .andExpect(status().isNoContent());
        assertEquals(CallReviews.MOST_CHARACTERS, ((String) notes().get(0).get("text")).length());
        assertEquals(1, chat.size());
    }

    @Test
    void theRoomKeepsTheLatestNotesOfThisPullRequestUntilTheCallEnds() throws Exception {
        setUp();
        walk(call.ada);
        for (int i = 0; i < CallReviews.MOST_NOTES + 3; i++) {
            note(call.teacher, "{\"path\":\"src/planner/WeekView.java\",\"line\":\"R1\",\"text\":\"note " + i + "\"}")
                    .andExpect(status().isNoContent());
        }
        List<Map<String, Object>> notes = notes();
        assertEquals(CallReviews.MOST_NOTES, notes.size());
        assertEquals("note 3", notes.get(0).get("text"));
        assertEquals("note " + (CallReviews.MOST_NOTES + 2), notes.get(notes.size() - 1).get("text"));
        reviews.ended(new CallEnded(call.room, Instant.EPOCH, Instant.EPOCH.plusSeconds(60), List.of()));
        assertTrue(notes().isEmpty());
    }

    @Test
    void longNotesKeepTheNewestThatFitSoTheSectionStaysInTheRoomsState() throws Exception {
        setUp();
        walk(call.ada);
        String long4ByteWords = "\uD83D\uDE80".repeat(CallReviews.MOST_CHARACTERS);
        for (int i = 0; i < CallReviews.MOST_NOTES; i++) {
            note(call.teacher, "{\"path\":\"src/planner/WeekView.java\",\"line\":\"R1\",\"text\":\"" + i + " " + long4ByteWords + "\"}")
                    .andExpect(status().isNoContent());
        }
        List<Map<String, Object>> notes = notes();
        assertFalse(notes.isEmpty(), "the section is still in the room's state");
        assertTrue(((String) notes.get(notes.size() - 1).get("text")).startsWith((CallReviews.MOST_NOTES - 1) + " "), "the newest note stays");
        Object section = call.store.directory.current(call.roomName()).get("review");
        int size = new ObjectMapper().writeValueAsBytes(section).length;
        assertTrue(size <= CallReviews.MOST_BYTES, "the review section is " + size + " bytes");
        assertEquals(CallReviews.MOST_NOTES, chat.size(), "every note still went to the chat");
    }

    @Test
    void aPathIsEncodedInTheLinkSoItCanNeverEndTheMarker() {
        assertEquals(BASE + "/docs/my%20notes%7Cv2%5D.md#L4", CallReviews.permalink(BASE, "docs/my notes|v2].md", 4));
        assertEquals(BASE + "/src/%C3%A9t%C3%A9/A.java#L1", CallReviews.permalink(BASE, "src/été/A.java", 1));
    }
}
