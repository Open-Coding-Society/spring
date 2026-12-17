package com.open.spring.mvc.calls.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.relay.CallRelayRestController;
import com.open.spring.mvc.calls.video.InCallTestCall;
import com.open.spring.mvc.person.Person;

/**
 * Share code: snapshots on the relay's code channel (one a second, at most calls.code.max-bytes of
 * text), the latest kept for late joiners (GET /api/calls/{id}/code), Stop for the sharer or a
 * moderator (DELETE), the envelope's code key, and the TV's window of about twelve lines.
 */
class CallCodeHttpTest {

    private final ObjectMapper json = new ObjectMapper();
    private InCallTestCall call;
    private CallCodeSettings settings;
    private CallCodeSnapshots snapshots;

    private void setUp() {
        call = InCallTestCall.galene();
        settings = new CallCodeSettings();
        snapshots = new CallCodeSnapshots(call.seats, call.store.directory, call.store.transport(), settings,
                call.store.scheduler.clock);
        call.store.with(new CallCodeSection(snapshots));
        call.store.with(new CallCodeChannel(snapshots, settings, call.store.properties, call.store.policy));
        var calls = call.calls();
        call.serve(new CallRelayRestController(calls, call.store.relay), new CallCodeApiRestController(calls, snapshots));
        call.joins(call.teacher);
        call.joins(call.ada);
        call.joins(call.niko);
    }

    private ResultActions share(Person person, String text, int line) throws Exception {
        String payload = "{\"language\":\"java\",\"title\":\"Loops\",\"line\":" + line + ",\"text\":"
                + json.writeValueAsString(text) + "}";
        return call.send(post("/api/calls/relay").content("{\"callId\":" + call.id() + ",\"channel\":\"code\",\"payload\":"
                + payload + "}"), person);
    }

    @Test
    void aSnapshotReachesTheCallAndWaitsForLateJoiners() throws Exception {
        setUp();
        share(call.ada, "for (int i = 0; i < 3; i++) {\n  System.out.println(i);\n}", 2).andExpect(status().isNoContent());

        call.get("/api/calls/" + call.id() + "/code", call.niko).andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("for (int i = 0; i < 3; i++) {\n  System.out.println(i);\n}"))
                .andExpect(jsonPath("$.language").value("java"))
                .andExpect(jsonPath("$.line").value(2))
                .andExpect(jsonPath("$.from").value(InCallTestCall.identity(call.ada)));
        assertEquals(Map.of("identity", InCallTestCall.identity(call.ada), "language", "java", "title", "Loops"),
                new CallCodeSection(snapshots).stateFor(call.room).orElseThrow());
    }

    @Test
    void aSnapshotIsOneASecondAndNoLargerThanTheSetting() throws Exception {
        setUp();
        settings.setMaxBytes(64);
        share(call.ada, "x".repeat(65), 1).andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.reason").value("TOO_LARGE"));
        call.store.scheduler.advance(Duration.ofSeconds(2)); // a refused snapshot still counts toward the rate
        share(call.ada, "a", 1).andExpect(status().isNoContent());
        share(call.ada, "b", 1).andExpect(status().isNoContent());
        share(call.ada, "c", 1).andExpect(status().isTooManyRequests());
        call.store.scheduler.advance(Duration.ofSeconds(1));
        share(call.ada, "d", 1).andExpect(status().isNoContent());
        call.send(post("/api/calls/relay").content("{\"callId\":" + call.id() + ",\"channel\":\"code\",\"payload\":{\"text\":5}}"), call.niko)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("invalid_body"));
    }

    @Test
    void onlyTheSharerOrAModeratorStopsIt() throws Exception {
        setUp();
        share(call.ada, "int x = 1;", 1).andExpect(status().isNoContent());
        call.send(delete("/api/calls/" + call.id() + "/code"), call.niko).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ALLOWED"));
        call.send(delete("/api/calls/" + call.id() + "/code"), call.teacher).andExpect(status().isNoContent());
        call.get("/api/calls/" + call.id() + "/code", call.niko).andExpect(status().isNoContent());
        assertTrue(new CallCodeSection(snapshots).stateFor(call.room).isEmpty());

        share(call.ada, "int y = 2;", 1).andExpect(status().isNoContent());
        call.send(delete("/api/calls/" + call.id() + "/code"), call.ada).andExpect(status().isNoContent());
        call.get("/api/calls/" + call.id() + "/code", call.stranger).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_MEMBER"));
    }

    @Test
    void anotherSharerTakesOverAndTheCallsEndClearsIt() throws Exception {
        setUp();
        share(call.ada, "a", 1).andExpect(status().isNoContent());
        share(call.niko, "b", 1).andExpect(status().isNoContent());
        call.get("/api/calls/" + call.id() + "/code", call.teacher).andExpect(jsonPath("$.text").value("b"));
        snapshots.ended(new CallEnded(call.room, Instant.EPOCH, call.store.scheduler.clock.instant(), List.of()));
        call.get("/api/calls/" + call.id() + "/code", call.teacher).andExpect(status().isNoContent());
    }

    @Test
    @SuppressWarnings("unchecked")
    void theTvGetsTwelveLinesAroundTheSharersLineWithARoleAndNoName() throws Exception {
        setUp();
        String text = IntStream.rangeClosed(1, 40).mapToObj(n -> "line " + n).collect(Collectors.joining("\n"));
        share(call.ada, text, 20).andExpect(status().isNoContent());

        Map<String, Object> tv = (Map<String, Object>) new CallCodeFeedSection(snapshots)
                .feedFor(call.room, call.store.scheduler.clock.instant(), false).orElseThrow();
        List<String> lines = (List<String>) tv.get("lines");
        assertEquals(12, lines.size());
        assertEquals(14, tv.get("first"), "twelve lines, the sharer's line in the middle");
        assertTrue(lines.contains("line 20"));
        assertEquals(20, tv.get("line"));
        assertEquals(40, tv.get("total"));
        assertEquals("student", tv.get("role"));
        assertFalse(tv.containsKey("from"));
    }
}
