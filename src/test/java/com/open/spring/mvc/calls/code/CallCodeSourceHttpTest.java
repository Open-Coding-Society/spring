package com.open.spring.mvc.calls.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.relay.CallRelayRestController;
import com.open.spring.mvc.calls.video.InCallTestCall;
import com.open.spring.mvc.person.Person;

/**
 * Code by link through the in-call code channel: a snapshot may carry first (its first line's real number) and
 * source (the file at its pinned commit); Spring rebuilds the permalink from checked parts, drops a source that
 * doesn't check out, numbers the TV's window from first and gives the TV the chip without the repo's owner.
 */
class CallCodeSourceHttpTest {

    private static final String SHA = "4f1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e6f7a8b9c";
    private final ObjectMapper json = new ObjectMapper();
    private InCallTestCall call;
    private CallCodeSnapshots snapshots;

    private void setUp(InCallTestCall testCall) {
        call = testCall;
        snapshots = new CallCodeSnapshots(call.seats, call.store.directory, call.store.transport(), new CallCodeSettings(),
                call.store.scheduler.clock);
        call.store.with(new CallCodeSection(snapshots));
        call.store.with(new CallCodeChannel(snapshots, new CallCodeSettings(), call.store.properties, call.store.policy));
        call.serve(new CallRelayRestController(call.calls(), call.store.relay), new CallCodeApiRestController(call.calls(), snapshots));
        call.joins(call.mentor);
        call.joins(call.ada);
    }

    private ResultActions share(Person person, String source) throws Exception {
        String text = IntStream.rangeClosed(5, 45).mapToObj(n -> "line " + n).collect(Collectors.joining("\n"));
        String payload = "{\"language\":\"java\",\"title\":\"src/Login.java\",\"first\":5,\"line\":25,\"text\":"
                + json.writeValueAsString(text) + (source == null ? "" : ",\"source\":" + source) + "}";
        return call.send(post("/api/calls/relay").content("{\"callId\":" + call.id() + ",\"channel\":\"code\",\"payload\":" + payload + "}"),
                person);
    }

    @Test
    void codeByLinkKeepsItsRealLineNumbersAndItsPermalink() throws Exception {
        for (InCallTestCall testCall : new InCallTestCall[] {InCallTestCall.galene()}) {
            setUp(testCall);
            share(call.mentor, "{\"repo\":\"ocs-demo/comm-and-cap\",\"path\":\"src/Login.java\",\"sha\":\"" + SHA
                    + "\",\"startLine\":10,\"endLine\":40,\"permalink\":\"javascript:alert(1)\"}").andExpect(status().isNoContent());
            call.get("/api/calls/" + call.id() + "/code", call.ada).andExpect(status().isOk())
                    .andExpect(jsonPath("$.first").value(5))
                    .andExpect(jsonPath("$.line").value(25))
                    .andExpect(jsonPath("$.source.permalink").value("https://github.com/ocs-demo/comm-and-cap/blob/" + SHA + "/src/Login.java#L10-L40"));

            Map<String, Object> tv = snapshots.forTv(call.roomName()).orElseThrow();
            assertEquals(19, tv.get("first"));
            assertEquals(25, tv.get("line"));
            assertEquals(45, tv.get("total"));
            assertEquals("line 19", ((List<?>) tv.get("lines")).get(0));
            assertEquals(Map.of("repo", "comm-and-cap", "path", "src/Login.java", "startLine", 10, "endLine", 40, "sha", "4f1c2d3"),
                    tv.get("source"));
        }
    }

    @Test
    void aSourceThatDoesntCheckOutIsDroppedAndTheCodeStillShares() throws Exception {
        setUp(InCallTestCall.galene());
        share(call.mentor, "{\"repo\":\"ocs-demo/comm-and-cap\",\"path\":\"../../etc/passwd\",\"sha\":\"" + SHA + "\"}")
                .andExpect(status().isNoContent());
        call.get("/api/calls/" + call.id() + "/code", call.ada).andExpect(status().isOk()).andExpect(jsonPath("$.source").doesNotExist());
        assertNull(snapshots.forTv(call.roomName()).orElseThrow().get("source"));
        assertNull(CallCodeSnapshots.sourceOf(json.readTree("{\"repo\":\"ocs-demo/comm-and-cap\",\"path\":\"a.java\",\"sha\":\"main\"}")));
    }
}
