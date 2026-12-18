package com.open.spring.mvc.calls.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.test.web.servlet.ResultActions;

import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.video.InCallTestCall;
import com.open.spring.mvc.github.GitHubStub;
import com.open.spring.mvc.person.Person;

/**
 * The pull request walkthrough: PUT /api/calls/{id}/walk moves the presenter's position (the first sender
 * presents; a moderator takes over by moving it; anyone else is NOT_PRESENTER), at most once per
 * calls.walk.min-interval-ms in the long run, over Galène and the mesh. The position is the room's walk section,
 * small whatever the pull request's size, and the TV gets the hunk by role.
 */
class CallWalkHttpTest {

    private static final String PULL = "https://github.com/ocs-demo/comm-and-cap/pull/7";

    private static ResultActions walk(CodeTogetherCall github, Person person, String body) throws Exception {
        return github.send(put("/api/calls/" + github.id() + "/walk").content(body), person);
    }

    private static CodeTogetherCall started(InCallTestCall call) {
        CodeTogetherCall github = CodeTogetherCall.on(call, "").withMainAndPull7();
        call.joins(call.teacher);
        call.joins(call.mentor);
        call.joins(call.ada);
        call.joins(call.niko);
        return github;
    }

    @Test
    void theFirstToOpenItPresentsAndEveryoneElseFollowsTheRoomState() throws Exception {
        for (InCallTestCall call : new InCallTestCall[] {InCallTestCall.galene(), InCallTestCall.mesh()}) {
            try (CodeTogetherCall github = started(call)) {
                walk(github, call.ada, "{\"url\":\"" + PULL + "\"}").andExpect(status().isOk())
                        .andExpect(jsonPath("$.presenter").value(InCallTestCall.identity(call.ada)))
                        .andExpect(jsonPath("$.role").value("student"))
                        .andExpect(jsonPath("$.file").value("src/planner/WeekView.java"))
                        .andExpect(jsonPath("$.hunk").value(0))
                        .andExpect(jsonPath("$.seq").value(1))
                        .andExpect(jsonPath("$.headSha").value(CodeTogetherCall.SHA));
                call.store.scheduler.advance(Duration.ofSeconds(1));
                walk(github, call.ada, "{\"url\":\"" + PULL + "\",\"file\":\"src/planner/Planner.java\",\"hunk\":0,\"line\":\"R11\"}")
                        .andExpect(status().isOk()).andExpect(jsonPath("$.seq").value(2)).andExpect(jsonPath("$.line").value("R11"));

                @SuppressWarnings("unchecked")
                Map<String, Object> walkSection = new ObjectMapper().convertValue(call.store.directory.current(call.roomName()).get("walk"), Map.class);
                assertEquals("src/planner/Planner.java", walkSection.get("file"));
                assertEquals("R11", walkSection.get("line"));
                assertEquals(1, github.gitHub.count(CodeTogetherCall.REPO + "/pulls/7"), "moves never ask GitHub again");
            }
        }
    }

    @Test
    void onlyThePresenterMovesItAndAModeratorTakesOverByMovingIt() throws Exception {
        try (CodeTogetherCall github = started(InCallTestCall.galene())) {
            InCallTestCall call = github.call;
            walk(github, call.ada, "{\"url\":\"" + PULL + "\"}").andExpect(status().isOk());
            call.store.scheduler.advance(Duration.ofSeconds(1));
            walk(github, call.niko, "{\"url\":\"" + PULL + "\",\"hunk\":0}").andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.reason").value("NOT_PRESENTER"));
            github.send(delete("/api/calls/" + github.id() + "/walk"), call.niko).andExpect(status().isForbidden());
            walk(github, call.teacher, "{\"url\":\"" + PULL + "\",\"file\":\"src/planner/Planner.java\"}").andExpect(status().isOk())
                    .andExpect(jsonPath("$.presenter").value(InCallTestCall.identity(call.teacher)))
                    .andExpect(jsonPath("$.role").value("teacher"));
            call.store.scheduler.advance(Duration.ofSeconds(1));
            walk(github, call.ada, "{\"url\":\"" + PULL + "\"}").andExpect(status().isForbidden());
            github.send(delete("/api/calls/" + github.id() + "/walk"), call.teacher).andExpect(status().isNoContent());
            assertFalse(call.store.directory.current(call.roomName()).containsKey("walk"));
        }
    }

    @Test
    void movesComeAtMostOncePerIntervalInTheLongRun() throws Exception {
        try (CodeTogetherCall github = started(InCallTestCall.galene())) {
            github.walkSettings.setMinIntervalMs(300);
            InCallTestCall call = github.call;
            walk(github, call.ada, "{\"url\":\"" + PULL + "\"}").andExpect(status().isOk());
            walk(github, call.ada, "{\"url\":\"" + PULL + "\",\"hunk\":0}").andExpect(status().isOk());
            walk(github, call.ada, "{\"url\":\"" + PULL + "\",\"hunk\":0}").andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.reason").value("SLOW_DOWN")).andExpect(header().exists("Retry-After"));
            call.store.scheduler.advance(Duration.ofMillis(300));
            walk(github, call.ada, "{\"url\":\"" + PULL + "\",\"hunk\":0}").andExpect(status().isOk());
        }
    }

    @Test
    void theTvGetsTheHunkAroundTheSelectedLineByRoleAndTheCallsEndClearsIt() throws Exception {
        try (CodeTogetherCall github = started(InCallTestCall.mesh())) {
            InCallTestCall call = github.call;
            walk(github, call.mentor, "{\"url\":\"" + PULL + "\",\"file\":\"src/planner/Planner.java\",\"line\":\"L10\"}")
                    .andExpect(status().isOk());
            Map<String, Object> tv = github.walks.forTv(call.roomName()).orElseThrow();
            assertEquals("mentor", tv.get("role"));
            assertEquals(7, tv.get("number"));
            assertEquals("src/planner/Planner.java", tv.get("path"));
            assertEquals(9, tv.get("additions"));
            assertEquals(13, tv.get("deletions"));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> lines = (List<Map<String, Object>>) tv.get("lines");
            assertEquals("removed", lines.get(0).get("kind"));
            assertEquals(10, lines.get(0).get("old"));
            assertEquals(Boolean.TRUE, lines.get(0).get("selected"));
            String feed = github.json.writeValueAsString(tv);
            assertFalse(feed.contains(InCallTestCall.identity(call.mentor)), "no identity on the TV");
            assertFalse(feed.contains("mentor\",\"name"), "no name on the TV");

            github.walks.ended(new CallEnded(call.room, Instant.EPOCH, Instant.EPOCH.plusSeconds(60), List.of()));
            assertTrue(github.walks.forTv(call.roomName()).isEmpty());
        }
    }

    @Test
    void theWalkSectionStaysSmallWithFortyFiles() throws Exception {
        try (CodeTogetherCall github = started(InCallTestCall.galene())) {
            List<Map<String, Object>> files = new ArrayList<>();
            for (int n = 1; n <= 40; n++) {
                StringBuilder patch = new StringBuilder("@@ -1,40 +1,40 @@");
                for (int line = 1; line <= 40; line++) {
                    patch.append("\n-    old").append(line).append("();\n+    renamedForTheWalkthrough").append(line).append("();");
                }
                files.add(Map.of("filename", "src/planner/File" + n + ".java", "status", "modified", "additions", 40,
                        "deletions", 40, "patch", patch.toString()));
            }
            byte[] body = github.json.writeValueAsBytes(files);
            github.gitHub.answer(CodeTogetherCall.REPO + "/pulls/7/files?per_page=40", request -> new GitHubStub.Answer(200, Map.of(), body, false));
            walk(github, github.call.ada, "{\"url\":\"" + PULL + "\",\"file\":\"src/planner/File40.java\",\"hunk\":0,\"line\":\"R40\"}")
                    .andExpect(status().isOk());
            Object section = github.call.store.directory.current(github.call.roomName()).get("walk");
            int size = github.json.writeValueAsBytes(section).length;
            assertTrue(size < 1024, "the walk section is " + size + " bytes");
            int tvSize = github.json.writeValueAsBytes(github.walks.forTv(github.call.roomName()).orElseThrow()).length;
            assertTrue(tvSize < 8192, "the TV's hunk is " + tvSize + " bytes");
        }
    }

    @Test
    void aReloadReadsThePullRequestAgainSoTheRoomWalksItsNewCommits() throws Exception {
        for (InCallTestCall call : new InCallTestCall[] {InCallTestCall.galene(), InCallTestCall.mesh()}) {
            try (CodeTogetherCall github = started(call)) {
                walk(github, call.ada, "{\"url\":\"" + PULL + "\"}").andExpect(status().isOk())
                        .andExpect(jsonPath("$.headSha").value(CodeTogetherCall.SHA));
                String pushed = "5a".repeat(20);
                byte[] moved = new String(GitHubStub.fixture("pull.json"), StandardCharsets.UTF_8).replace(CodeTogetherCall.SHA, pushed)
                        .getBytes(StandardCharsets.UTF_8);
                github.gitHub.answer(CodeTogetherCall.REPO + "/pulls/7", asked -> new GitHubStub.Answer(200, Map.of(), moved, false));
                github.gitHub.answer(CodeTogetherCall.REPO + "/commits/" + pushed + "/check-runs?per_page=100", 200, "check-runs.json");
                call.store.scheduler.advance(Duration.ofMinutes(11));
                walk(github, call.ada, "{\"url\":\"" + PULL + "\",\"file\":\"src/planner/Planner.java\"}").andExpect(status().isOk())
                        .andExpect(jsonPath("$.headSha").value(CodeTogetherCall.SHA));
                assertEquals(1, github.gitHub.count(CodeTogetherCall.REPO + "/pulls/7"), "a move reads nothing");
                call.store.scheduler.advance(Duration.ofSeconds(1));
                walk(github, call.niko, "{\"url\":\"" + PULL + "\",\"reload\":true}").andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.reason").value("NOT_PRESENTER"));
                walk(github, call.ada, "{\"url\":\"" + PULL + "\",\"file\":\"src/planner/Planner.java\",\"reload\":true}")
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.headSha").value(pushed))
                        .andExpect(jsonPath("$.file").value("src/planner/Planner.java"))
                        .andExpect(jsonPath("$.presenter").value(InCallTestCall.identity(call.ada)));
                assertEquals(2, github.gitHub.count(CodeTogetherCall.REPO + "/pulls/7"));
            }
        }
    }
}
