package com.open.spring.mvc.calls.video;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.MeshRelay;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.person.Person;

/**
 * Play a video on the TV: PUT /api/calls/{id}/video {link}, POST .../video/state {playing, position,
 * volume}, GET and DELETE, over Galène and the mesh: who may, the server's reading of the link, the
 * remote's two posts a second, the paired TV's feed, and the call's end clearing it.
 */
class CallVideoHttpTest {

    private static final String VIDEO = "https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=1m30s";
    private final ObjectMapper json = new ObjectMapper();

    private InCallTestCall call;
    private CallVideoSettings settings;
    private CallVideoService video;
    private final java.util.Set<String> onStage = new java.util.HashSet<>();

    private void setUp(InCallTestCall testCall) {
        call = testCall;
        settings = new CallVideoSettings();
        settings.setEnabled(true);
        video = new CallVideoService(call.seats, call.store.transport(), call.store.limits, settings,
                (room, identity) -> onStage.contains(identity), call.store.scheduler.clock);
        call.serve(new CallVideoApiRestController(call.calls(), video));
    }

    private org.springframework.test.web.servlet.ResultActions start(Person person, String link) throws Exception {
        return call.send(put("/api/calls/" + call.id() + "/video").content("{\"link\":" + json.writeValueAsString(link) + "}"), person);
    }

    private org.springframework.test.web.servlet.ResultActions remote(Person person, String body) throws Exception {
        return call.send(post("/api/calls/" + call.id() + "/video/state").content(body), person);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aTeacherPlaysALinkAndTheRoomAndItsTvGetIt() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);

        start(call.teacher, VIDEO).andExpect(status().isOk())
                .andExpect(jsonPath("$.videoId").value("dQw4w9WgXcQ"))
                .andExpect(jsonPath("$.start").value(90))
                .andExpect(jsonPath("$.playing").value(false))
                .andExpect(jsonPath("$.position").value(90.0))
                .andExpect(jsonPath("$.startedBy").value("teacher"))
                .andExpect(jsonPath("$.stampedAt").value(call.store.scheduler.clock.instant().toString()));

        ArgumentCaptor<Map<String, Object>> message = ArgumentCaptor.forClass(Map.class);
        verify(call.store.galene).relay(eq(call.roomName()), message.capture(), isNull(), eq(true));
        assertEquals("video", message.getValue().get("channel"));
        assertEquals("dQw4w9WgXcQ", ((JsonNode) message.getValue().get("data")).get("videoId").asText());
        call.get("/api/calls/" + call.id() + "/video", call.ada).andExpect(status().isOk())
                .andExpect(jsonPath("$.videoId").value("dQw4w9WgXcQ"));
    }

    @Test
    void aLinkSpringDoesNotAcceptIsRefusedWithItsReason() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);
        for (String link : List.of("https://youtube.com.example.org/watch?v=dQw4w9WgXcQ",
                "https://www.youtube.com/playlist?list=PL1234567890", "javascript:alert(1)", "")) {
            start(call.teacher, link).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.reason").value("VIDEO_LINK_NOT_ALLOWED"));
        }
        call.send(put("/api/calls/" + call.id() + "/video").content("{}"), call.teacher)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("VIDEO_LINK_NOT_ALLOWED"));
    }

    @Test
    void everyLinkInTheSharedFixtureIsReadAsThePageReadsIt() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);
        JsonNode fixture;
        try (InputStream in = getClass().getResourceAsStream("/calls/video-links.json")) {
            fixture = json.readTree(in);
        }
        for (JsonNode row : fixture.get("allowed")) {
            call.store.scheduler.advance(Duration.ofSeconds(5));
            start(call.teacher, row.get("link").asText()).andExpect(status().isOk())
                    .andExpect(jsonPath("$.videoId").value(row.get("id").asText()))
                    .andExpect(jsonPath("$.start").value(row.get("start").asInt()));
        }
    }

    @Test
    void aStudentStartsOneOnlyOnStageAndWhenTheSchoolAllowsIt() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.ada);

        start(call.ada, VIDEO).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_ALLOWED"));
        settings.setStudents(true);
        start(call.ada, VIDEO).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_PRESENTER"));
        onStage.add(InCallTestCall.identity(call.ada));
        start(call.ada, VIDEO).andExpect(status().isOk()).andExpect(jsonPath("$.startedBy").value("student"));
    }

    @Test
    void onlyTheOneWhoStartedItOrAModeratorWorksTheRemote() throws Exception {
        setUp(InCallTestCall.galene());
        settings.setStudents(true);
        call.joins(call.teacher);
        call.joins(call.ada);
        call.joins(call.niko);
        onStage.add(InCallTestCall.identity(call.ada));
        start(call.ada, VIDEO).andExpect(status().isOk());

        remote(call.niko, "{\"playing\":true,\"position\":91,\"volume\":80}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ALLOWED"));
        call.store.scheduler.advance(Duration.ofSeconds(3));
        remote(call.ada, "{\"playing\":true,\"position\":91.5,\"volume\":80}").andExpect(status().isOk())
                .andExpect(jsonPath("$.playing").value(true)).andExpect(jsonPath("$.position").value(91.5))
                .andExpect(jsonPath("$.volume").value(80))
                .andExpect(jsonPath("$.stampedAt").value(call.store.scheduler.clock.instant().toString()));
        remote(call.teacher, "{\"playing\":false,\"position\":100,\"volume\":100}").andExpect(status().isOk())
                .andExpect(jsonPath("$.captions").value(false));
        call.store.scheduler.advance(Duration.ofSeconds(3));
        remote(call.teacher, "{\"playing\":false,\"position\":100,\"volume\":100,\"captions\":true}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.captions").value(true));
        call.store.scheduler.advance(Duration.ofSeconds(3));
        remote(call.teacher, "{\"playing\":true,\"position\":100,\"volume\":100}").andExpect(status().isOk())
                .andExpect(jsonPath("$.captions").value(true));
        call.store.scheduler.advance(Duration.ofSeconds(3));
        remote(call.ada, "{\"playing\":true,\"position\":-1,\"volume\":80}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("invalid_body"));
        remote(call.ada, "{\"playing\":true,\"position\":1,\"volume\":101}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("invalid_body"));
    }

    @Test
    void theRemoteSendsAtMostTwoASecond() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);
        start(call.teacher, VIDEO).andExpect(status().isOk());

        remote(call.teacher, "{\"playing\":true,\"position\":90,\"volume\":100}").andExpect(status().isOk());
        remote(call.teacher, "{\"playing\":true,\"position\":90,\"volume\":100}").andExpect(status().isOk());
        remote(call.teacher, "{\"playing\":true,\"position\":90,\"volume\":100}")
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.reason").value("SLOW_DOWN"));
        call.store.scheduler.advance(Duration.ofMillis(600));
        remote(call.teacher, "{\"playing\":true,\"position\":90,\"volume\":100}").andExpect(status().isOk());
    }

    @Test
    void aMemberWhoIsNotInTheCallAndSomeoneOutsideTheRoomAreRefused() throws Exception {
        setUp(InCallTestCall.galene());
        start(call.teacher, VIDEO).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_IN_CALL"));
        call.get("/api/calls/" + call.id() + "/video", call.stranger).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_MEMBER"));
        remote(call.teacher, "{\"playing\":true,\"position\":1,\"volume\":1}").andExpect(status().isForbidden());
    }

    @Test
    void whileTheSettingIsOffEveryRouteSaysSo() throws Exception {
        setUp(InCallTestCall.galene());
        settings.setEnabled(false);
        call.joins(call.teacher);
        start(call.teacher, VIDEO).andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("VIDEO_OFF"));
        call.get("/api/calls/" + call.id() + "/video", call.teacher).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("VIDEO_OFF"));
    }

    @Test
    void stopAndTheCallsEndClearIt() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);
        call.joins(call.ada);
        start(call.teacher, VIDEO).andExpect(status().isOk());
        call.send(delete("/api/calls/" + call.id() + "/video"), call.ada).andExpect(status().isForbidden());
        call.send(delete("/api/calls/" + call.id() + "/video"), call.teacher).andExpect(status().isNoContent());
        call.get("/api/calls/" + call.id() + "/video", call.ada).andExpect(status().isNoContent());

        start(call.teacher, VIDEO).andExpect(status().isOk());
        video.ended(new CallEnded(call.room, Instant.EPOCH, call.store.scheduler.clock.instant(), List.of()));
        call.get("/api/calls/" + call.id() + "/video", call.ada).andExpect(status().isNoContent());
        verify(call.store.galene, atLeastOnce()).relay(anyString(), any(), any(), anyBoolean());
    }

    @Test
    @SuppressWarnings("unchecked")
    void thePairedTvReadsItFromItsFeedWithARoleAndNoName() throws Exception {
        setUp(InCallTestCall.galene());
        call.joins(call.teacher);
        CallVideoFeedSection section = new CallVideoFeedSection(video);
        assertTrue(section.feedFor(call.room, call.store.scheduler.clock.instant(), true).isEmpty());
        start(call.teacher, VIDEO).andExpect(status().isOk());

        Map<String, Object> fed = (Map<String, Object>) section.feedFor(call.room, call.store.scheduler.clock.instant(), false).orElseThrow();
        assertEquals("video", section.name());
        assertEquals("dQw4w9WgXcQ", fed.get("videoId"));
        assertEquals("teacher", fed.get("startedBy"));
        assertEquals(false, fed.get("captions"));
        assertFalse(fed.containsKey("sender"), "the TV gets no one's identity");
    }

    @Test
    void onTheMeshEveryPageGetsItAsARelayFrame() throws Exception {
        setUp(InCallTestCall.mesh());
        call.joins(call.teacher);
        var teacher = new com.open.spring.mvc.calls.CallParticipant(InCallTestCall.identity(call.teacher), "teacher", java.util.Set.of("ROLE_TEACHER"));
        MeshRelay.Joined page = call.store.mesh.join(call.roomName(), teacher.identity(),
                call.store.mesh.issuePass(call.roomName(), teacher.identity()));

        start(call.teacher, VIDEO).andExpect(status().isOk());

        List<JsonNode> frames = call.store.meshFrames.stream()
                .filter(frame -> frame.getKey().equals(MeshRelay.TOPIC + page.inbox()))
                .map(frame -> json.<JsonNode>valueToTree(frame.getValue()))
                .filter(frame -> "relay".equals(frame.path("type").asText()))
                .toList();
        assertEquals(1, frames.size());
        assertEquals("video", frames.get(0).get("channel").asText());
        assertEquals("dQw4w9WgXcQ", frames.get(0).get("data").get("videoId").asText());
    }
}
