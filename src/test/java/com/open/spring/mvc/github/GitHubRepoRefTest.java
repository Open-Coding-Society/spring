package com.open.spring.mvc.github;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** owner/name, refs and file paths: the only parts a GitHub request's address is built from. */
class GitHubRepoRefTest {

    @Test
    void aRepoIsOwnerSlashNameAsGitHubAllowsThem() {
        GitHubRepoRef repo = GitHubRepoRef.parse("Open-Coding-Society/pages");

        assertEquals("Open-Coding-Society", repo.owner());
        assertEquals("pages", repo.name());
        assertEquals("Open-Coding-Society/pages", repo.toString());
        assertEquals("/repos/Open-Coding-Society/pages", repo.path());
        assertEquals(GitHubRepoRef.parse("open-coding-society/PAGES").key(), repo.key(), "GitHub's names ignore case");
        for (String bad : List.of("https://github.com/a/b", "../etc", "a/b/c", "a b/c", "-a/b", "a/..", "a/.", "a", "", "a/b\n",
                "a/b?x=1", "a%2fb/c", "a/" + "n".repeat(101), "o".repeat(40) + "/b")) {
            assertFalse(GitHubRepoRef.isRepo(bad), bad);
            assertThrows(GitHubException.class, () -> GitHubRepoRef.parse(bad), bad);
        }
        assertFalse(GitHubRepoRef.isRepo(null));
    }

    @Test
    void aRefIsABranchTagOrShaWithNoWayOutOfItsPlace() {
        for (String good : List.of("main", "feature/login-form", "v1.2.0", "0123456789abcdef0123456789abcdef01234567")) {
            assertEquals(good, GitHubPaths.ref(good));
        }
        for (String bad : List.of("", "..", "a/../b", "a//b", "/main", "main/", "ma in", "main\n", "%2e%2e", "a".repeat(201))) {
            assertThrows(GitHubException.class, () -> GitHubPaths.ref(bad), bad);
        }
        assertTrue(GitHubPaths.isFullSha("0123456789abcdef0123456789abcdef01234567"));
        assertFalse(GitHubPaths.isFullSha("main"));
    }

    @Test
    void aFilePathIsEncodedOneNameAtATime() {
        assertEquals("src/Login.java", GitHubPaths.filePath("src/Login.java"));
        assertEquals("docs/Meeting%20Notes.md", GitHubPaths.filePath("docs/Meeting Notes.md"));
        assertEquals("docs/%C3%A9t%C3%A9.md", GitHubPaths.filePath("docs/été.md"));
        assertEquals("notes/v2%2B(draft).md", GitHubPaths.filePath("notes/v2+(draft).md"));
        for (String bad : List.of("", "..", "../secrets.txt", "src/../../x", "%2e%2e/secrets.txt", ".%2E/x", "src//Login.java",
                "/src/Login.java", "src/", "src/Login\n.java", "src\\Login.java", "a\u0000b")) {
            assertThrows(GitHubException.class, () -> GitHubPaths.filePath(bad), bad);
        }
    }
}
