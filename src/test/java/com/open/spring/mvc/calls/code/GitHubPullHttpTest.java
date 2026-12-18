package com.open.spring.mvc.calls.code;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.open.spring.mvc.calls.video.InCallTestCall;
import com.open.spring.mvc.github.GitHubStub;
import com.open.spring.mvc.person.Person;

/**
 * The walkthrough's pull request: GET /api/github/pull?call=&url= answers its title, state, checks and files with
 * their patches, capped at pr-max-files and patch-max-kb, with no author login anywhere; private repos and people
 * outside the call are refused.
 */
class GitHubPullHttpTest {

    private static final String PULL = "https://github.com/ocs-demo/comm-and-cap/pull/7";

    private static ResultActions read(CodeTogetherCall github, Person person, String link) throws Exception {
        return github.send(MockMvcRequestBuilders.get("/api/github/pull").param("call", String.valueOf(github.id())).param("url", link), person);
    }

    @Test
    void aPullRequestComesWithItsChecksFilesAndPatchesOnBothTransports() throws Exception {
        for (InCallTestCall call : new InCallTestCall[] {InCallTestCall.galene(), InCallTestCall.mesh()}) {
            try (CodeTogetherCall github = CodeTogetherCall.on(call, "").withMainAndPull7()) {
                call.joins(call.teacher);
                call.joins(call.ada);
                String body = read(github, call.ada, PULL).andExpect(status().isOk())
                        .andExpect(jsonPath("$.repo").value("ocs-demo/comm-and-cap"))
                        .andExpect(jsonPath("$.number").value(7))
                        .andExpect(jsonPath("$.title").value("Week view for the planner"))
                        .andExpect(jsonPath("$.state").value("open"))
                        .andExpect(jsonPath("$.base").value("main"))
                        .andExpect(jsonPath("$.head").value("week-view"))
                        .andExpect(jsonPath("$.headSha").value(CodeTogetherCall.SHA))
                        .andExpect(jsonPath("$.checks.state").value("failing"))
                        .andExpect(jsonPath("$.checks.failing[0]").value("test"))
                        .andExpect(jsonPath("$.files.length()").value(3))
                        .andExpect(jsonPath("$.files[0].path").value("src/planner/WeekView.java"))
                        .andExpect(jsonPath("$.files[0].status").value("added"))
                        .andExpect(jsonPath("$.files[0].truncated").value(false))
                        .andExpect(jsonPath("$.files[1].patch").value(org.hamcrest.Matchers.startsWith("@@ -10,3 +10,2 @@")))
                        .andExpect(jsonPath("$.moreFiles").value(0))
                        .andExpect(jsonPath("$.permalinkBase").value("https://github.com/ocs-demo/comm-and-cap/blob/" + CodeTogetherCall.SHA))
                        .andReturn().getResponse().getContentAsString();
                assertFalse(body.contains("callstudent1-gh"), "the author's login never leaves Spring");
                assertFalse(body.contains("avatar"), "no avatar either");
            }
        }
    }

    @Test
    void filesAndPatchesAreCappedAndSayWhatWasLeftOut() throws Exception {
        try (CodeTogetherCall github = CodeTogetherCall.on(InCallTestCall.galene(), "")) {
            github.shareSettings.setPrMaxFiles(2);
            github.shareSettings.setPatchMaxKb(1);
            github.withMainAndPull7();
            List<Map<String, Object>> files = new ArrayList<>();
            StringBuilder patch = new StringBuilder("@@ -1,0 +1,200 @@");
            for (int n = 1; n <= 200; n++) {
                patch.append("\n+    int value").append(n).append(" = ").append(n).append(';');
            }
            files.add(Map.of("filename", "src/Big.java", "status", "added", "additions", 200, "deletions", 0, "patch", patch.toString()));
            files.add(Map.of("filename", "src/Huge.json", "status", "modified", "additions", 9000, "deletions", 12));
            byte[] body = github.json.writeValueAsBytes(files);
            github.gitHub.answer(CodeTogetherCall.REPO + "/pulls/7/files?per_page=2", request -> new GitHubStub.Answer(200, Map.of(), body, false));
            github.call.joins(github.call.teacher);
            github.call.joins(github.call.ada);
            String answer = read(github, github.call.ada, PULL).andExpect(status().isOk())
                    .andExpect(jsonPath("$.files.length()").value(2))
                    .andExpect(jsonPath("$.moreFiles").value(1))
                    .andExpect(jsonPath("$.files[0].truncated").value(true))
                    .andExpect(jsonPath("$.files[0].patch").value(org.hamcrest.Matchers.endsWith(";")))
                    .andExpect(jsonPath("$.files[1].patch").value(""))
                    .andExpect(jsonPath("$.files[1].truncated").value(true))
                    .andReturn().getResponse().getContentAsString();
            int patchBytes = github.json.readTree(answer).at("/files/0/patch").asText().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            org.junit.jupiter.api.Assertions.assertTrue(patchBytes <= 1024, "the patch is " + patchBytes + " bytes");
        }
    }

    @Test
    void aPrivateRepoAndPeopleOutsideTheCallAreRefused() throws Exception {
        try (CodeTogetherCall github = CodeTogetherCall.on(InCallTestCall.galene(), "school-token")) {
            github.gitHub.answer("/repos/ocs-demo/secret", 200, "repo-private.json");
            github.call.joins(github.call.teacher);
            github.call.joins(github.call.ada);
            read(github, github.call.ada, "https://github.com/ocs-demo/secret/pull/1")
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("GITHUB_REPO_PRIVATE"));
            read(github, github.call.niko, PULL).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_IN_CALL"));
            read(github, github.call.ada, "https://github.com/ocs-demo/comm-and-cap/issues/7")
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("GITHUB_LINK_NOT_ALLOWED"));
        }
    }
}
