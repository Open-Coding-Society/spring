package com.open.spring.mvc.calls.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.relay.CallRelayRestController;
import com.open.spring.mvc.calls.video.InCallTestCall;
import com.open.spring.mvc.person.Person;

/**
 * Board in the room: the presenter or a moderator posts the board's summary on the relay's board channel; Spring
 * keeps only column names, counts and up to calls.board.tv-cards titles (no assignee, no avatar), for the room's
 * state and the TV's feed, until Stop or the call's end. Galène and the mesh.
 */
class CallBoardChannelTest {

    private final ObjectMapper json = new ObjectMapper();
    private InCallTestCall call;
    private CallBoards boards;
    private final Set<String> onStage = new HashSet<>();

    private void setUp(InCallTestCall testCall) {
        call = testCall;
        CallBoardSettings settings = new CallBoardSettings();
        settings.setTvCards(2);
        boards = new CallBoards(call.store.directory, settings);
        call.store.with(new CallBoardSections(boards));
        call.store.with(new CallBoardChannel(boards, call.seats, (room, identity) -> onStage.contains(identity)));
        call.serve(new CallRelayRestController(call.calls(), call.store.relay));
        call.joins(call.teacher);
        call.joins(call.ada);
    }

    private ResultActions post(Person person, String payload) throws Exception {
        return call.send(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/calls/relay")
                .content("{\"callId\":" + call.id() + ",\"channel\":\"board\",\"payload\":" + payload + "}"), person);
    }

    private static final String BOARD = "{\"title\":\"Sprint 4\",\"columns\":["
            + "{\"name\":\"To do\",\"count\":5,\"titles\":[\"Week view\",\"Login page\",\"Dark mode\"],\"assignees\":[\"callstudent1-gh\"]},"
            + "{\"name\":\"Done\",\"count\":1,\"titles\":[\"<img src=x onerror=alert(1)>\"],\"avatar\":\"https://avatars.example/1\"}]}";

    @Test
    void aModeratorShowsTheBoardAndOnlyNamesCountsAndTitlesAreKept() throws Exception {
        for (InCallTestCall testCall : new InCallTestCall[] {InCallTestCall.galene()}) {
            setUp(testCall);
            post(call.teacher, BOARD).andExpect(status().isNoContent());
            Map<String, Object> tv = boards.forTv(call.roomName()).orElseThrow();
            String feed = json.writeValueAsString(tv);
            assertEquals("{\"title\":\"Sprint 4\",\"columns\":[{\"name\":\"To do\",\"count\":5,\"titles\":[\"Week view\",\"Login page\"]},"
                    + "{\"name\":\"Done\",\"count\":1,\"titles\":[\"<img src=x onerror=alert(1)>\"]}]}", feed);
            assertFalse(feed.contains("callstudent1-gh"));
            assertFalse(feed.contains("avatar"));
            assertTrue(call.store.directory.current(call.roomName()).containsKey("board"));
        }
    }

    @Test
    void onlyThePresenterOrAModeratorShowsItAndStopOrTheCallsEndClearsIt() throws Exception {
        setUp(InCallTestCall.galene());
        post(call.ada, BOARD).andExpect(status().isForbidden());
        onStage.add(InCallTestCall.identity(call.ada));
        post(call.ada, BOARD).andExpect(status().isNoContent());
        call.store.scheduler.advance(Duration.ofSeconds(2));
        post(call.ada, "{\"stopped\":true}").andExpect(status().isNoContent());
        assertTrue(boards.forTv(call.roomName()).isEmpty());
        call.store.scheduler.advance(Duration.ofSeconds(2));
        post(call.teacher, BOARD).andExpect(status().isNoContent());
        boards.ended(new CallEnded(call.room, Instant.EPOCH, Instant.EPOCH.plusSeconds(60), List.of()));
        assertTrue(boards.forTv(call.roomName()).isEmpty());
    }

    @Test
    void aBoardThatIsntOneIsRefused() throws Exception {
        setUp(InCallTestCall.galene());
        post(call.teacher, "{\"columns\":[]}").andExpect(status().isBadRequest());
        call.store.scheduler.advance(Duration.ofSeconds(2));
        post(call.teacher, "{\"columns\":[{\"name\":7,\"count\":1}]}").andExpect(status().isBadRequest());
        call.store.scheduler.advance(Duration.ofSeconds(2));
        post(call.teacher, "{\"columns\":[{\"name\":\"To do\",\"count\":-1}]}").andExpect(status().isBadRequest());
    }
}
