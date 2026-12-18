package com.open.spring.mvc.calls.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.open.spring.mvc.calls.video.InCallTestCall;
import com.open.spring.mvc.person.Person;

/**
 * Code by link: GET /api/github/file?call=&url= pins a file link's ref to its commit, reads the file at that sha and
 * answers a window around the chosen lines, on Galène and the mesh; too big, binary, private, people outside the
 * call and the per-person limit are refused.
 */
class GitHubFileHttpTest {

    private static final String LINK = "https://github.com/ocs-demo/comm-and-cap/blob/main/src/Login.java#L10-L40";

    private static ResultActions read(CodeTogetherCall github, Person person, String link) throws Exception {
        return github.send(MockMvcRequestBuilders.get("/api/github/file").param("call", String.valueOf(github.id())).param("url", link), person);
    }

    private static CodeTogetherCall loginJava(InCallTestCall call) {
        CodeTogetherCall github = CodeTogetherCall.on(call, "").withMainAndPull7();
        github.file("src/Login.java", 400, n -> "line " + n);
        call.joins(call.teacher); // a student's call waits for a teacher
        call.joins(call.mentor);
        call.joins(call.ada);
        return github;
    }

    @Test
    void aFileLinkIsReadAtItsCommitAroundTheChosenLinesOnBothTransports() throws Exception {
        for (InCallTestCall call : new InCallTestCall[] {InCallTestCall.galene(), InCallTestCall.mesh()}) {
            try (CodeTogetherCall github = loginJava(call)) {
                github.shareSettings.setFileWindowLines(41);
                read(github, call.mentor, LINK).andExpect(status().isOk())
                        .andExpect(jsonPath("$.repo").value("ocs-demo/comm-and-cap"))
                        .andExpect(jsonPath("$.ref").value("main"))
                        .andExpect(jsonPath("$.sha").value(CodeTogetherCall.SHA))
                        .andExpect(jsonPath("$.path").value("src/Login.java"))
                        .andExpect(jsonPath("$.startLine").value(10))
                        .andExpect(jsonPath("$.endLine").value(40))
                        .andExpect(jsonPath("$.firstLine").value(5))
                        .andExpect(jsonPath("$.lines.length()").value(41))
                        .andExpect(jsonPath("$.lines[0]").value("line 5"))
                        .andExpect(jsonPath("$.totalLines").value(400))
                        .andExpect(jsonPath("$.language").value("java"))
                        .andExpect(jsonPath("$.permalink").value("https://github.com/ocs-demo/comm-and-cap/blob/"
                                + CodeTogetherCall.SHA + "/src/Login.java#L10-L40"));
                assertEquals(1, github.gitHub.count(CodeTogetherCall.REPO + "/commits/main"), "the ref is pinned once");
            }
        }
    }

    @Test
    void theWindowNeverPassesTheSettingAndALinkWithoutLinesStartsAtTheTop() throws Exception {
        try (CodeTogetherCall github = loginJava(InCallTestCall.galene())) {
            github.shareSettings.setFileWindowLines(300);
            read(github, github.call.ada, "https://github.com/ocs-demo/comm-and-cap/blob/main/src/Login.java").andExpect(status().isOk())
                    .andExpect(jsonPath("$.firstLine").value(1))
                    .andExpect(jsonPath("$.lines.length()").value(300))
                    .andExpect(jsonPath("$.startLine").doesNotExist());
            read(github, github.call.ada, "https://github.com/ocs-demo/comm-and-cap/blob/main/src/Login.java#L390").andExpect(status().isOk())
                    .andExpect(jsonPath("$.firstLine").value(101))
                    .andExpect(jsonPath("$.lines.length()").value(300));
        }
    }

    @Test
    void aBigFileOrABinaryOneIsRefusedWithItsOwnReason() throws Exception {
        try (CodeTogetherCall github = loginJava(InCallTestCall.galene())) {
            github.gitHub.answer(CodeTogetherCall.REPO + "/contents/data/data.csv?ref=" + CodeTogetherCall.SHA, 200, "contents-too-big.json");
            github.gitHub.answer(CodeTogetherCall.REPO + "/contents/assets/logo.png?ref=" + CodeTogetherCall.SHA, 200, "contents-binary.json");
            github.file("src/Big.java", 20_000, n -> "// a line long enough to add up past the limit " + n);
            read(github, github.call.ada, "https://github.com/ocs-demo/comm-and-cap/blob/main/data/data.csv")
                    .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.reason").value("GITHUB_FILE_TOO_BIG"));
            read(github, github.call.ada, "https://github.com/ocs-demo/comm-and-cap/blob/main/src/Big.java")
                    .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.reason").value("GITHUB_FILE_TOO_BIG"));
            read(github, github.call.ada, "https://github.com/ocs-demo/comm-and-cap/blob/main/assets/logo.png")
                    .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.reason").value("GITHUB_FILE_BINARY"));
        }
    }

    @Test
    void aPrivateRepoAndAMissingFileAndAnythingButAFileLinkAreRefused() throws Exception {
        try (CodeTogetherCall github = CodeTogetherCall.on(InCallTestCall.galene(), "school-token")) {
            github.call.joins(github.call.teacher);
            github.call.joins(github.call.ada);
            github.gitHub.answer("/repos/ocs-demo/secret", 200, "repo-private.json");
            read(github, github.call.ada, "https://github.com/ocs-demo/secret/blob/main/README.md")
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("GITHUB_REPO_PRIVATE"));
            github.gitHub.answer(CodeTogetherCall.REPO, 200, "repo.json");
            github.gitHub.answer(CodeTogetherCall.REPO + "/commits/main", 200, "commit.json");
            read(github, github.call.ada, "https://github.com/ocs-demo/comm-and-cap/blob/main/src/Gone.java")
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("GITHUB_NOT_FOUND"));
            read(github, github.call.ada, "https://github.com/ocs-demo/comm-and-cap/pull/7")
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("GITHUB_LINK_NOT_ALLOWED"));
            read(github, github.call.ada, "https://evil.example/ocs-demo/comm-and-cap/blob/main/src/Login.java")
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("GITHUB_LINK_NOT_ALLOWED"));
        }
    }

    @Test
    void onlySomeoneInTheCallMayReadAndEachPersonHasTheirOwnShareAMinute() throws Exception {
        try (CodeTogetherCall github = loginJava(InCallTestCall.galene())) {
            read(github, github.call.niko, LINK).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_IN_CALL"));
            read(github, github.call.stranger, LINK).andExpect(status().isForbidden());
            github.shareSettings.setPersonPerMinute(2);
            read(github, github.call.ada, LINK).andExpect(status().isOk());
            read(github, github.call.ada, LINK).andExpect(status().isOk());
            read(github, github.call.ada, LINK).andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.reason").value("SLOW_DOWN")).andExpect(header().exists("Retry-After"));
            read(github, github.call.mentor, LINK).andExpect(status().isOk());
        }
    }
}
