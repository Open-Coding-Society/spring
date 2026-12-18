package com.open.spring.mvc.github;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Every link a person gives, read against the fixture Pages' GitHubLinks reads too
 * (src/test/resources/github/github-links.json, byte-identical with pages tests/fixtures/github-links.json).
 */
class GitHubLinkRulesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode fixture() throws IOException {
        try (InputStream in = GitHubLinkRulesTest.class.getResourceAsStream("/github/github-links.json")) {
            return JSON.readTree(in);
        }
    }

    @Test
    void everyLinkInTheSharedFixtureReadsAsPagesReadsIt() throws IOException {
        JsonNode cases = fixture().get("cases");
        assertTrue(cases.size() > 60, "the fixture lost its cases");
        List<String> wrong = new ArrayList<>();
        for (JsonNode item : cases) {
            Optional<GitHubLink> link = GitHubLinkRules.parse(item.get("link").asText());
            JsonNode got = link.isPresent() ? JSON.valueToTree(link.get().fields()) : JSON.nullNode();
            if (!got.equals(item.get("expect"))) {
                wrong.add(item.get("name").asText() + ": " + got);
            }
        }
        assertEquals(List.of(), wrong);
    }

    @Test
    void aLinkThatIsntGitHubsIsRefusedWithItsReason() {
        GitHubException refused = org.junit.jupiter.api.Assertions.assertThrows(GitHubException.class,
                () -> GitHubLinkRules.require("https://evil.example/ocs-demo/nova"));

        assertEquals(GitHubException.Code.LINK_NOT_ALLOWED, refused.getCode());
        assertEquals("GITHUB_LINK_NOT_ALLOWED", refused.getCode().reason());
        assertFalse(refused.getMessage().contains("evil.example"), "the link a person typed isn't echoed into logs");
    }

    @Test
    void requireOfAKindRefusesTheOtherKinds() {
        assertEquals("pull", GitHubLinkRules.require("https://github.com/ocs-demo/comm-and-cap/pull/7/files", "pull").kind());
        GitHubException refused = org.junit.jupiter.api.Assertions.assertThrows(GitHubException.class,
                () -> GitHubLinkRules.require("https://github.com/ocs-demo/comm-and-cap/pull/7", "blob"));
        assertEquals(GitHubException.Code.LINK_NOT_ALLOWED, refused.getCode());
    }

    @Test
    void aBlobLinkKnowsItsRepo() {
        GitHubLink link = GitHubLinkRules.require("https://github.com/ocs-demo/comm-and-cap/blob/main/src/Login.java#L10-L40", "blob");

        assertEquals(new GitHubRepoRef("ocs-demo", "comm-and-cap"), link.repoRef());
        assertEquals(10, link.startLine());
        assertEquals(40, link.endLine());
    }

    @Test
    void aVeryLongLinkIsRefusedBeforeItIsRead() {
        String longPath = "a/".repeat(2000) + "b.java";
        assertEquals(Optional.empty(), GitHubLinkRules.parse("https://github.com/ocs-demo/nova/blob/main/" + longPath));
        assertEquals(Optional.empty(), GitHubLinkRules.parse(null));
    }
}
